package app.lectio.feature.bookreader.tools

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.text.Collator

/**
 * Una app del móvil que acepta un texto con `ACTION_PROCESS_TEXT` (G610): un diccionario, un traductor, una
 * enciclopedia. Se lanza por su componente —[packageName] y [activityName]—, no por la intención suelta, para que
 * el texto vaya exactamente a la que se tocó. [label] es su nombre y [icon] su icono, como los da el sistema; sin
 * icono, la hoja deja el hueco.
 */
data class ProcessTextApp(
    val packageName: String,
    val activityName: String,
    val label: String,
    val icon: Drawable?,
)

/**
 * El diccionario del lector cómodo (G610): las apps instaladas que aceptan un texto para procesarlo, y cómo
 * mandarles uno. **No usa la red**: Lectio solo pregunta al sistema qué apps hay y le pasa la palabra a la que se
 * elija; lo que haga esa app es cosa suya.
 *
 * Desde Android 11 el sistema solo deja ver las apps que el manifiesto declara buscar, y el de `:feature:bookreader`
 * lleva el `<queries>` de esta misma intención ([queryIntent]); `DictionaryQueriesTest` vigila que coincidan. Sin
 * él, la lista vendría vacía en cualquier móvil.
 *
 * De la lista se quitan las dos Lectio ([LECTIO_PACKAGES]) y el paquete que pregunta: mandarse la palabra a sí
 * misma abriría otra pantalla de Lectio en lugar de un diccionario.
 */
object ProcessTextApps {
    /** El tipo del texto que se manda, el mismo que el `<data android:mimeType>` del manifiesto. */
    const val MIME_TYPE: String = "text/plain"

    /** Las dos Lectio, la de publicación y la de depuración (CLAUDE.md, regla 9): nunca son un diccionario. */
    val LECTIO_PACKAGES: Set<String> = setOf("app.lectio.trainer", "app.lectio.trainer.debug")

    /** La intención con que se pregunta qué apps hay: `ACTION_PROCESS_TEXT` sobre [MIME_TYPE]. */
    fun queryIntent(): Intent = Intent(Intent.ACTION_PROCESS_TEXT).setType(MIME_TYPE)

    /** Las apps que aceptan un texto, vistas desde [context]: sin las Lectio ni el propio paquete de [context]. */
    fun query(context: Context): List<ProcessTextApp> = query(context.packageManager, context.packageName)

    /**
     * Las apps que aceptan un texto según [pm], sin las de [LECTIO_PACKAGES] ni [ownPackage], una vez cada una y
     * ordenadas por su nombre en el idioma del móvil. Ninguna es una lista vacía, y la hoja lo dice.
     */
    fun query(
        pm: PackageManager,
        ownPackage: String,
    ): List<ProcessTextApp> {
        val excluded = LECTIO_PACKAGES + ownPackage
        val collator = Collator.getInstance()
        return resolve(pm)
            .mapNotNull { info -> info.activityInfo?.let { info to it } }
            .filter { (_, activity) -> activity.packageName !in excluded }
            .distinctBy { (_, activity) -> activity.packageName to activity.name }
            .map { (info, activity) ->
                ProcessTextApp(
                    packageName = activity.packageName,
                    activityName = activity.name,
                    label = info.loadLabel(pm).toString(),
                    icon = runCatching { info.loadIcon(pm) }.getOrNull(),
                )
            }
            .sortedWith(compareBy(collator) { app: ProcessTextApp -> app.label }.thenBy { it.packageName })
    }

    /**
     * La intención que manda [text] a [app]: `ACTION_PROCESS_TEXT` a su componente, con el texto en
     * `EXTRA_PROCESS_TEXT` y **de solo lectura** (`EXTRA_PROCESS_TEXT_READONLY`): el libro no se edita, así que la
     * app no debe ofrecer cambiarlo.
     */
    fun intentFor(
        app: ProcessTextApp,
        text: String,
    ): Intent = queryIntent()
        .setClassName(app.packageName, app.activityName)
        .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
        .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)

    /**
     * Manda [text] a [app] desde [context]. Falso si la app ya no está —se desinstaló con la hoja abierta— o no deja
     * que la abran: no hay nada más que hacer, y la hoja sigue ahí. Desde un contexto que no es una actividad, en una
     * tarea nueva, como pide Android.
     */
    fun launch(
        context: Context,
        app: ProcessTextApp,
        text: String,
    ): Boolean {
        val intent = intentFor(app, text)
        if (context.activityOrNull() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No se pudo abrir ${app.packageName}/${app.activityName}", e)
            false
        } catch (e: SecurityException) {
            Log.w(TAG, "No se pudo abrir ${app.packageName}/${app.activityName}", e)
            false
        }
    }

    private fun resolve(pm: PackageManager): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(queryIntent(), PackageManager.ResolveInfoFlags.of(0))
        } else {
            resolveBeforeTiramisu(pm)
        }

    /** La forma de antes de Android 13, con las banderas en un `Int`; desde la 13 está obsoleta. */
    @Suppress("DEPRECATION")
    private fun resolveBeforeTiramisu(pm: PackageManager): List<ResolveInfo> =
        pm.queryIntentActivities(queryIntent(), 0)

    /** La actividad detrás de este contexto, si la hay: el de Compose puede ser un envoltorio de ella. */
    private fun Context.activityOrNull(): Activity? {
        var current: Context? = this
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }
}

/**
 * Las apps que aceptan un texto, preguntadas una vez al componerse la hoja del diccionario: son unas pocas, y el
 * sistema contesta enseguida. Si se instala una con la hoja abierta, sale la próxima vez que se abra.
 */
@Composable
fun rememberProcessTextApps(): List<ProcessTextApp> {
    val context = LocalContext.current
    return remember(context) { ProcessTextApps.query(context) }
}

private const val TAG = "ProcessTextApps"
