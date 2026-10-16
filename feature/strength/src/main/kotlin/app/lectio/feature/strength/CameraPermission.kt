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
 * Es el mismo patrón que el permiso de los avisos en Ajustes (`SettingsRoute`): no se sabe si Android dejó de preguntar
 * hasta que se le pregunta, así que sin conceder se dice [CameraAccess.DENIED], y [CameraAccess.BLOCKED] solo tras una
 * negativa en la que Android ya no ofrecería el diálogo.
 */

/** Lo que se sabe sin preguntar: concedido o no. `CAMERA` se pide en ejecución en todas las versiones desde la 26. */
internal fun cameraAccess(context: Context): CameraAccess =
    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
        CameraAccess.GRANTED
    } else {
        CameraAccess.DENIED
    }

/**
 * Tras una negativa: [CameraAccess.DENIED] si Android volvería a preguntar, [CameraAccess.BLOCKED] si no. Sin actividad
 * —una vista previa— se queda en `DENIED`: no se puede saber, y `BLOCKED` es la afirmación más fuerte de las dos.
 */
internal fun deniedAccess(context: Context): CameraAccess {
    val activity = context.findActivity() ?: return CameraAccess.DENIED
    return if (activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
        CameraAccess.DENIED
    } else {
        CameraAccess.BLOCKED
    }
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
