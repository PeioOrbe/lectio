package app.lectio.feature.strength

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/*
 * El permiso de la cámara (fase 12, contrato de la capa B §6.1): se pide al entrar en la sección y, sin él, la pantalla
 * lo dice y no graba. `CAMERA` lo declara `:data:strength`, el único módulo del que puede llegar al manifiesto
 * (`CameraPermissionOriginTest`, en :app); aquí solo se pide y se mira.
 *
 * No se sabe si Android dejó de preguntar hasta que se le pregunta, así que sin conceder se dice [CameraAccess.DENIED],
 * y [CameraAccess.BLOCKED] solo cuando una petición lo **demuestra** ([afterRequest], L6-5): no es el patrón de Ajustes
 * (`SettingsRoute`), que lo deduce de una sola lectura y toma por negativa cerrar el diálogo sin elegir.
 */

/** Lo que se sabe sin preguntar: concedido o no. `CAMERA` se pide en ejecución en todas las versiones desde la 26. */
internal fun cameraAccess(context: Context): CameraAccess =
    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
        CameraAccess.GRANTED
    } else {
        CameraAccess.DENIED
    }

/**
 * Si Android enseñaría ahora la explicación del permiso de la cámara (`shouldShowRequestPermissionRationale`): true
 * tras una negativa en la que volvería a preguntar. Se lee **antes y después** de cada petición ([afterRequest]). null
 * sin actividad —una vista previa—, donde no se puede saber.
 */
internal fun cameraRationale(context: Context): Boolean? =
    context.findActivity()?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)

/**
 * Lo que dice una petición del permiso de la cámara, con la explicación de Android leída antes ([before]) y después
 * ([after]) de pedirlo (L6-5):
 * - concedido, [CameraAccess.GRANTED];
 * - [CameraAccess.BLOCKED] **solo si antes era true y después es false**: ya hubo una negativa —por eso Android
 *   enseñaba la explicación—, esta ha sido la segunda, y Android ya no vuelve a preguntar;
 * - en todo lo demás, [CameraAccess.DENIED], con «Permitir la cámara». Desde Android 11, cerrar el diálogo sin elegir
 *   —tocar fuera, atrás— no es una negativa: la explicación sigue como estaba, false la primera vez, y Android volvería
 *   a preguntar. Decir entonces que ya no pregunta sería falso, y mandaría a los ajustes del sistema por un permiso que
 *   un toque habría vuelto a pedir.
 *
 * Lo que esto no distingue: con la explicación a false antes y después, puede que el diálogo se cerrara sin elegir o
 * que Android ni lo enseñara —ya bloqueado en otra entrada a la sección—; la lectura no lo dice, y entre las dos se
 * elige la afirmación más débil. Sin actividad ([cameraRationale] null), también `DENIED`.
 */
internal fun afterRequest(
    granted: Boolean,
    before: Boolean?,
    after: Boolean?,
): CameraAccess = when {
    granted -> CameraAccess.GRANTED
    before == true && after == false -> CameraAccess.BLOCKED
    else -> CameraAccess.DENIED
}

/**
 * Lo que se sabe al volver a primer plano sin perder lo que solo se aprende preguntando: sin conceder y ya visto que
 * Android no pregunta, sigue [CameraAccess.BLOCKED]. De `BLOCKED` a concedido sí se cree lo nuevo, que es volver de
 * los ajustes del sistema con el permiso dado.
 */
internal fun keeping(
    previous: CameraAccess,
    now: CameraAccess,
): CameraAccess = if (now == CameraAccess.DENIED && previous == CameraAccess.BLOCKED) previous else now

/** Los ajustes de esta app en el sistema, que es lo único que queda cuando Android ya no pregunta. */
internal fun openAppSettings(context: Context) {
    val app = Uri.fromParts("package", context.packageName, null)
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    launchOrIgnore { context.startActivity(intent) }
}

/**
 * Lanza algo del sistema y **no se cae si no hay quien lo atienda**: no se dice nada porque no ha pasado nada (como en
 * Ajustes).
 */
internal inline fun launchOrIgnore(launch: () -> Unit) {
    try {
        launch()
    } catch (ignored: ActivityNotFoundException) {
        // sin actividad que lo atienda no hay nada que conceder
    }
}

/** La actividad que hay debajo del `Context` de Compose, o null si no hay ninguna (una vista previa). */
private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
