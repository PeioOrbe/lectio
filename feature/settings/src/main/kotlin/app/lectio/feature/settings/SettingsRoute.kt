package app.lectio.feature.settings

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lectio.domain.ExportFormat

/**
 * Ajustes (docs/07 §9). Aquí vive lo que necesita una actividad y el ViewModel no tiene: los dos
 * selectores del sistema de la sección «Datos», el permiso de avisar de las sondas diferidas y compartir
 * el registro de fallos de Diagnóstico.
 *
 * **Un lanzador por formato** y no uno con el tipo variable: `CreateDocument` recibe el tipo MIME al
 * construirse, así que con uno solo el selector propondría siempre la misma extensión. Además, con el
 * formato metido en el sitio de la llamada, girar la pantalla con el selector abierto no puede perder qué
 * se iba a escribir: el lanzador se vuelve a registrar en el mismo punto y su resultado llega al mismo
 * `when`. No hace falta guardar nada.
 */
@Composable
fun SettingsRoute(
    onBack: () -> Unit,
    onOpenTimingCheck: () -> Unit,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    var access by remember { mutableStateOf(notificationAccess(context)) }
    // Volver de los ajustes del sistema puede haber concedido el permiso, y de eso nadie avisa: se
    // vuelve a mirar al reanudar. Lo que no se hace es degradar BLOCKED a DENIED, que es lo que dice
    // `keeping`.
    LifecycleResumeEffect(Unit) {
        access = keeping(access, notificationAccess(context))
        onPauseOrDispose { }
    }

    val exports = rememberExportLaunchers(viewModel::onIntent)
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
        // Cancelar devuelve null y no es un fallo: no se restaura nada y no se dice nada.
        if (picked != null) viewModel.onIntent(SettingsIntent.RestoreFrom(picked.toString()))
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Denegar no apaga el interruptor: el lector quiere las sondas. Lo que cambia es que no llegará
        // ningún aviso, y quién puede arreglarlo —él aquí, o Android ya nunca— lo dice `deniedAccess`.
        access = if (granted) NotificationAccess.GRANTED else deniedAccess(context)
    }

    SettingsScreen(state, access) { intent ->
        when (intent) {
            SettingsIntent.Back -> onBack()
            SettingsIntent.OpenTimingCheck -> onOpenTimingCheck()
            is SettingsIntent.ExportRequested -> launchOrIgnore { exports.launch(intent.format) }
            SettingsIntent.RestoreRequested -> launchOrIgnore { restorePicker.launch(ExportFiles.RESTORE_TYPES) }
            SettingsIntent.RequestNotificationAccess ->
                launchOrIgnore { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
            SettingsIntent.OpenSystemNotificationSettings -> openNotificationSettings(context)
            is SettingsIntent.ShareFailureLog -> shareFailureLog(context, intent.text)
            is SettingsIntent.SetDeferredRetention -> {
                viewModel.onIntent(intent)
                if (worthAsking(intent.enabled, access)) {
                    launchOrIgnore { askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
                }
            }
            else -> viewModel.onIntent(intent)
        }
    }
}

/**
 * Los tres lanzadores de exportación, uno por formato, con el reparto por formato **dentro** y no en el
 * `when` de los intents de [SettingsRoute]: allí ese `when` anidado subía la complejidad del `when` de
 * fuera por encima del umbral del proyecto, que es de todo el proyecto y no se sube por una pantalla.
 *
 * No es una pieza que recuerde nada: los lanzadores ya los recuerda [rememberExportLaunchers], y esto solo
 * los nombra juntos.
 */
private class ExportLaunchers(
    private val bundle: ManagedActivityResultLauncher<String, Uri?>,
    private val full: ManagedActivityResultLauncher<String, Uri?>,
    private val sessions: ManagedActivityResultLauncher<String, Uri?>,
) {
    /** Abre el selector del formato pedido con su nombre sugerido. */
    fun launch(format: ExportFormat) {
        val launcher = when (format) {
            ExportFormat.RESEARCH_BUNDLE -> bundle
            ExportFormat.FULL_JSON -> full
            ExportFormat.SESSIONS_CSV -> sessions
        }
        launcher.launch(ExportFiles.suggestedName(format))
    }
}

/** Los tres, cada uno registrado en su punto de la composición (ver el KDoc de [SettingsRoute]). */
@Composable
private fun rememberExportLaunchers(onIntent: (SettingsIntent) -> Unit): ExportLaunchers = ExportLaunchers(
    bundle = rememberExportLauncher(ExportFormat.RESEARCH_BUNDLE, onIntent),
    full = rememberExportLauncher(ExportFormat.FULL_JSON, onIntent),
    sessions = rememberExportLauncher(ExportFormat.SESSIONS_CSV, onIntent),
)

/**
 * Un lanzador de exportación para [format]: el tipo MIME va al selector y el nombre sugerido, a `launch`.
 *
 * El nombre es una sugerencia y el selector puede cambiarlo; quien escribe no lo vuelve a leer, así que
 * la pantalla no dice con qué nombre quedó el fichero —solo que quedó escrito—.
 */
@Composable
private fun rememberExportLauncher(
    format: ExportFormat,
    onIntent: (SettingsIntent) -> Unit,
): ManagedActivityResultLauncher<String, Uri?> = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument(ExportFiles.mimeType(format)),
) { destination ->
    if (destination != null) onIntent(SettingsIntent.ExportTo(format, destination.toString()))
}

/**
 * Si al mover el interruptor de las sondas hay algún permiso que pedir.
 *
 * Solo al **encender**, que es cuando el permiso significa algo, y solo si Android va a preguntar: ni
 * apagando, ni con el permiso ya concedido, ni si Android dejó de preguntar —ahí la pantalla ofrece los
 * ajustes del sistema, que es lo único que queda—, ni por debajo de la API 33, donde el permiso no existe.
 */
private fun worthAsking(
    enabling: Boolean,
    access: NotificationAccess,
): Boolean = enabling && access == NotificationAccess.DENIED

/**
 * Lanza algo del sistema y **no se cae si no hay quien lo atienda**: un móvil sin selector de documentos,
 * o sin la pantalla de permisos, existe. No se dice nada porque no ha pasado nada: nada se ha escrito y
 * nada se ha denegado, así que inventar un mensaje sería contar algo que no ocurrió.
 */
private inline fun launchOrIgnore(launch: () -> Unit) {
    try {
        launch()
    } catch (ignored: ActivityNotFoundException) {
        // sin actividad que lo atienda no hay nada que elegir ni nada que conceder
    }
}

/**
 * Si los avisos pueden llegar ahora mismo.
 *
 * Por debajo de la API 33 el permiso **no existe** y no hay nada que conceder: [NotificationAccess.NOT_NEEDED]
 * y no «denegado», que haría decir a la pantalla que falta un permiso que nunca va a hacer falta (docs/00 P1).
 *
 * Sin conceder sale [NotificationAccess.DENIED] y no `BLOCKED`, aunque Android lleve dos negativas de una
 * sesión anterior: antes de pedirlo nada los distingue, y lo único que se pierde es que el primer toque en
 * «permitir los avisos» no abra ningún diálogo. Decir «Android ya no preguntará» sin haberlo intentado
 * sería afirmar algo que no se ha comprobado.
 */
private fun notificationAccess(context: Context): NotificationAccess = when {
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> NotificationAccess.NOT_NEEDED
    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED ->
        NotificationAccess.GRANTED
    else -> NotificationAccess.DENIED
}

/**
 * Tras una negativa: si Android volvería a preguntar, [NotificationAccess.DENIED]; si no, `BLOCKED`, que es
 * lo que hace que la pantalla ofrezca los ajustes del sistema en vez de un botón que no abriría nada.
 *
 * Sin actividad —lo que pasa en una vista previa— se queda en `DENIED`: no se puede saber, y `BLOCKED` es
 * la afirmación más fuerte de las dos.
 */
private fun deniedAccess(context: Context): NotificationAccess {
    val activity = context.findActivity() ?: return NotificationAccess.DENIED
    return if (activity.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
        NotificationAccess.DENIED
    } else {
        NotificationAccess.BLOCKED
    }
}

/**
 * Lo que se sabe al reanudar, sin perder lo que solo se aprende preguntando: si el permiso sigue sin
 * conceder y ya se había visto que Android no vuelve a preguntar, sigue siendo `BLOCKED`. Al revés —de
 * `BLOCKED` a concedido— sí se cree lo nuevo, que es el caso de volver de los ajustes del sistema.
 */
private fun keeping(
    previous: NotificationAccess,
    now: NotificationAccess,
): NotificationAccess =
    if (now == NotificationAccess.DENIED && previous == NotificationAccess.BLOCKED) previous else now

/**
 * Los ajustes de avisos de esta aplicación, que es lo único que queda cuando Android ya no pregunta.
 * `ACTION_APP_NOTIFICATION_SETTINGS` existe desde la API 26, que es el `minSdk`.
 */
private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (ignored: ActivityNotFoundException) {
        // un sistema sin esa pantalla: no hay a dónde llevar al lector, y no se le cuenta nada falso
    }
}

/**
 * «Compartir» del registro de fallos (docs/10 §30b): el texto por `ACTION_SEND` como `text/plain`, a través
 * del selector del sistema. Lo inicia siempre el lector, desde el diálogo; el registro no sale del móvil de
 * ninguna otra forma.
 *
 * **Como texto y no como fichero**: así no hace falta un `FileProvider` ni tocar el manifiesto, y el tope de
 * 128 KiB del registro cabe en un `EXTRA_TEXT`. `FLAG_ACTIVITY_NEW_TASK` porque el `Context` de Compose puede
 * no ser una actividad, como en [openNotificationSettings]. Sin nadie que lo atienda no pasa nada y no se dice
 * nada: no se ha compartido nada.
 */
private fun shareFailureLog(
    context: Context,
    text: String,
) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)
    val chooser = Intent.createChooser(send, context.getString(R.string.settings_failure_log))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    launchOrIgnore { context.startActivity(chooser) }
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
