package app.lectio.feature.settings

import app.lectio.core.model.UserPreferences
import app.lectio.domain.ExportFormat
import app.lectio.domain.RestoreReport
import java.time.Instant

data class SettingsUiState(
    val loading: Boolean = true,
    val preferences: UserPreferences = UserPreferences(),
    /** Las secciones desplegadas; todas plegadas al entrar (docs/07 §9). */
    val expanded: Set<SettingsSection> = emptySet(),
    /** Lo que la sección «Datos» enseña, que no sale de los ajustes sino de las dos bases. */
    val data: DataUiState = DataUiState(),
    /**
     * La sección «Avanzado / experimental» (fase 9): los borradores de la dirección y del modelo, el
     * estado del envío, «Probar conexión» y el aviso de docs/10 §147b.
     */
    val advanced: AdvancedUiState = AdvancedUiState(),
    /**
     * El registro de fallos de Diagnóstico (docs/10 §30b), abierto en su diálogo, o null si no está en
     * pantalla. Se lee al abrirlo y no al entrar: el registro crece mientras la aplicación vive, y lo que
     * se enseña es lo que había al pedirlo.
     */
    val failureLog: FailureLogView? = null,
)

/**
 * Lo que el diálogo del registro de fallos enseña (Ajustes → Diagnóstico, docs/10 §30b).
 *
 * Dos casos y no un `String?`, para que la pantalla no tenga que decidir qué significa una cadena vacía:
 * [Empty] es «no hay nada que enseñar» —sin fichero, vacío o sin poder leerlo, que el puerto
 * `FailureLogReader` no distingue— y [Recorded] lleva el texto tal cual, que son solo instantes, etiquetas,
 * tipos de excepción y marcos de pila: nunca el mensaje de un fallo, que puede llevar texto del libro.
 */
sealed interface FailureLogView {
    data object Empty : FailureLogView

    data class Recorded(val text: String) : FailureLogView

    companion object {
        /** Lo que se enseña para lo que devolvió el registro: null o solo blancos es [Empty]. */
        fun of(text: String?): FailureLogView = if (text.isNullOrBlank()) Empty else Recorded(text)
    }
}

/**
 * Las ocho secciones de docs/07 §9, en su orden. La 8 existe desde la fase 9 y solo con el modelo del PC.
 *
 * [resettable] dice si la sección tiene «Restaurar», y va en el enum y no en la pantalla porque es una
 * propiedad de la sección: «Datos» no tiene ningún ajuste que restaurar —solo acciones— y un botón que
 * no restaura nada sería un botón que miente.
 */
enum class SettingsSection(val resettable: Boolean = true) {
    SPEED,
    TIMING,
    ORP,

    /**
     * La sección 4 de docs/07 §9, que llega con la fase 4: palabras por fijación, cómo se reparte
     * el tiempo del grupo, fijaciones por renglón y nivel de guía.
     */
    GROUPING,
    APPEARANCE,

    /**
     * La sección 6 de docs/07 §9, que llega por partes: el tamaño del trozo de lectura (fase 2, docs/10
     * §68d), la comprensión (fase 3: la fórmula, las preguntas por bloque y la seguridad), en la fase
     * 6, la sesión que «Entrenar» ofrece primero y la distancia a la pantalla (docs/07 §9), y en la fase
     * 7, las pruebas de retención diferidas y la hora de su aviso (docs/10 §94b y §141b). Las de
     * retención van aquí y no en «Datos», que es de exportar e importar: son parte de cómo se mide la
     * comprensión, como las preguntas por bloque.
     */
    TRAINING,

    /**
     * La sección 7 de docs/07 §9, que llega con la fase 7: exportar los tres formatos de docs/03 §5 y
     * restaurar un volcado.
     *
     * **No tiene «Borrar»**, y no por olvido: es la única operación capaz de destruir los «meses de
     * entrenamiento irreemplazables» de la regla 3 y ningún documento describe qué borraría (docs/08 §8,
     * decisión 3 al abrir la fase). **Ni tasa de muestreo del timing**: el punto 7 de docs/07 §9 la
     * enumera, pero no existe el ajuste en `UserPreferences`, y una fila que no cambia nada sería peor
     * que no tenerla.
     *
     * Por eso `resettable = false`: aquí no hay ajustes, solo acciones.
     */
    DATA(resettable = false),

    /**
     * La sección 8 de docs/07 §9, «Avanzado / experimental», que llega con la fase 9 y trae una sola cosa:
     * el modelo del PC que escribe las preguntas del libro (docs/10 §145–§148), con su dirección, su
     * modelo, «Probar conexión» y el aviso de §147b. El LLM en el dispositivo no existe (§149c) y el
     * seguimiento de la mirada es de la fase 10: no hay fila para ninguno de los dos, porque una fila que
     * no cambia nada sería peor que no tenerla.
     *
     * Sí tiene «Restaurar», y restaura lo que enseña: apaga la función, vacía la dirección, devuelve el
     * modelo de fábrica y borra el servidor aceptado y desde cuándo.
     */
    ADVANCED,
}

/**
 * La sección «Datos» (docs/07 §9 sección 7, docs/03 §5).
 *
 * Tres cosas y las tres por separado: qué se sabe de la copia diaria automática, qué operación hay en
 * curso y qué salió de la última. Mezclarlas en un «hecho» o un «error» perdería justo lo que docs/03 §5
 * pide decir de una restauración —qué entró, qué ya estaba y qué se dejó fuera con su motivo—.
 */
data class DataUiState(
    val dailyBackup: DailyBackupStatus = DailyBackupStatus.Unknown,
    /**
     * La operación en marcha, o null si no hay ninguna. Mientras hay una, los botones no responden:
     * dos exportaciones a la vez leerían las mismas bases dos veces por nada, y dos restauraciones
     * competirían por la misma transacción.
     */
    val running: DataOperation? = null,
    /** Lo último que salió, hasta que el lector lo cierra. Null es «todavía no se ha hecho nada». */
    val lastResult: DataResult? = null,
)

/** Qué se está haciendo. Los dos casos se dicen distinto porque tardan distinto y pueden fallar distinto. */
sealed interface DataOperation {
    data class Exporting(val format: ExportFormat) : DataOperation

    data object Restoring : DataOperation
}

/**
 * Qué salió de la última operación de «Datos».
 *
 * **No hay un caso «listo»**: una restauración que dice «listo» sin decir qué no entró es peor que una
 * que falla (regla 3), así que [Restored] lleva el informe entero y [Refused] lleva el motivo, que es
 * distinto en cada uno de los tres casos porque cada uno se arregla de otra forma.
 */
sealed interface DataResult {
    /** El fichero quedó escrito donde el lector eligió. */
    data class Exported(val format: ExportFormat) : DataResult

    /** Se restauró: [report] dice qué entró, qué ya estaba y qué se dejó fuera con su motivo. */
    data class Restored(val report: RestoreReport) : DataResult

    /** El fichero se leyó y **no se restaura nada**, por uno de los tres motivos de [RestoreRefusal]. */
    data class Refused(val refusal: RestoreRefusal) : DataResult

    /**
     * No se pudo, y se dice de qué operación. [detail] es lo que dijera el sistema —un permiso
     * caducado, un fichero borrado, el disco lleno—, o null si no dijo nada: **null es «no dijo», no
     * «sin motivo»**, y la pantalla no se inventa uno.
     */
    data class Failed(
        val operation: DataOperation,
        val detail: String?,
    ) : DataResult
}

/**
 * Por qué un fichero no se puede restaurar (docs/03 §5). Es el vocabulario de `BackupRefusal`
 * (:data:export) traído a esta pantalla, porque cada motivo se arregla distinto y «no se pudo
 * restaurar» a secas deja al lector sin saber si el fichero está roto, si es de otra aplicación o si es
 * suyo pero de una versión que esta no entiende.
 */
sealed interface RestoreRefusal {
    /** No es JSON, o no tiene la forma de un volcado de Lectio. */
    data object NotABackup : RestoreRefusal

    /**
     * Es un volcado de Lectio, pero de otro esquema. **Se rechaza en vez de intentarlo**: leer un
     * volcado de otra versión dejaría campos a su valor por defecto sin avisar, y un valor por defecto
     * en una medida no se distingue de una medida.
     */
    data class WrongSchema(
        val fileVersion: Int,
        val appVersion: Int,
    ) : RestoreRefusal

    /** El fichero se lee, pero una de sus tablas no encaja con los registros de esta versión. */
    data class BrokenTable(
        val table: String,
        val detail: String,
    ) : RestoreRefusal
}

/**
 * Qué se sabe de la copia diaria automática (docs/03 §5.1 punto 2 y §5.2).
 *
 * [Unknown] no es «no hay copia»: es «todavía no se ha leído la marca». Son cosas distintas y el tipo
 * las separa, porque decir «nunca se ha copiado» antes de mirarlo es afirmar algo que no se ha medido
 * (docs/00 P1).
 */
sealed interface DailyBackupStatus {
    data object Unknown : DailyBackupStatus

    /**
     * @param folder la carpeta donde se escribe, tal como la nombra quien escribe.
     * @param writable si esta versión de Android puede escribirla. En la API 26–28 no, y **hay que
     *  decirlo** (docs/03 §5.2): una copia que se cree hecha es peor que ninguna.
     * @param lastAt cuándo terminó bien la última, o null si no ha habido ninguna. Aquí null sí es
     *  «ninguna», porque la marca ya se ha leído.
     */
    data class Known(
        val folder: String,
        val writable: Boolean,
        val lastAt: Instant?,
    ) : DailyBackupStatus
}

sealed interface SettingsIntent {
    /** Un cambio cualquiera, como transformación de los ajustes vigentes. */
    data class Change(val transform: (UserPreferences) -> UserPreferences) : SettingsIntent

    /**
     * El interruptor de las sondas diferidas (docs/10 §141b), que no es un [Change] cualquiera: además
     * del ajuste mueve la constancia de **quién** las apagó y el instante desde el que cuentan las
     * omisiones de §96d, y eso necesita un reloj, que vive en el ViewModel.
     *
     * Al **encenderlo** la Route pide además `POST_NOTIFICATIONS`, que es cuando el permiso significa
     * algo. Denegarlo no apaga el interruptor: el lector quiere las sondas, y lo que cambia es que no
     * llegará ningún aviso y la sonda esperará a que abra la aplicación. Eso lo dice la pantalla.
     */
    data class SetDeferredRetention(val enabled: Boolean) : SettingsIntent

    /** «Restaurar valores por defecto» de una sección (docs/07 §9). */
    data class Reset(val section: SettingsSection) : SettingsIntent

    data class ToggleSection(val section: SettingsSection) : SettingsIntent

    /** Abre el bloque de calibración de docs/08 §7; no es un ajuste. */
    data object OpenTimingCheck : SettingsIntent

    /** Pide el selector del sistema para elegir dónde se escribe [format]. Lo abre la Route. */
    data class ExportRequested(val format: ExportFormat) : SettingsIntent

    /** El destino que eligió el lector, ya como `content://`. */
    data class ExportTo(
        val format: ExportFormat,
        val uri: String,
    ) : SettingsIntent

    /** Pide el selector para elegir el `lectio-full.json` que se restaura. Lo abre la Route. */
    data object RestoreRequested : SettingsIntent

    /** El fichero que eligió el lector, ya como `content://`. */
    data class RestoreFrom(val uri: String) : SettingsIntent

    /** Cierra el resultado de la última operación de «Datos». */
    data object DismissDataResult : SettingsIntent

    /** Vuelve a pedir el permiso de los avisos. Lo resuelve la Route. */
    data object RequestNotificationAccess : SettingsIntent

    /** Abre los ajustes del sistema de la aplicación, cuando Android ya no pregunta. Lo resuelve la Route. */
    data object OpenSystemNotificationSettings : SettingsIntent

    data object Back : SettingsIntent

    // --- Diagnóstico: el registro de fallos (docs/10 §30b). Los agrupa [FailureLogIntent] ---

    /** «Registro de fallos»: lee el registro y lo abre en su diálogo. */
    data object OpenFailureLog : FailureLogIntent

    /** «Cerrar» del diálogo, o tocar fuera: no cambia nada. */
    data object DismissFailureLog : FailureLogIntent

    /**
     * «Compartir» del diálogo: [text] sale por el selector del sistema (`ACTION_SEND`). Lo resuelve la Route,
     * que es quien tiene una actividad, y **solo lo inicia el lector**: el registro no sale del móvil de otra
     * forma.
     */
    data class ShareFailureLog(val text: String) : FailureLogIntent

    // --- «Avanzado / experimental» (fase 9): el modelo del PC. Los agrupa [RemoteModelIntent] ---

    /** Lo escrito en el campo de la dirección. Queda en borrador hasta «Guardar» o el aviso. */
    data class EditRemoteUrl(val text: String) : RemoteModelIntent

    /** Lo escrito en el campo del modelo, también en borrador. */
    data class EditRemoteModel(val text: String) : RemoteModelIntent

    /**
     * «Guardar», o la tecla de terminar de cualquiera de los dos campos: escribe los dos borradores. Con la
     * función encendida y otra dirección, el envío queda sin confirmar y se abre el aviso (docs/10 §147b).
     */
    data object SaveRemote : RemoteModelIntent

    /**
     * El interruptor. Encender **no enciende**: con una dirección que sirve abre el aviso, y solo
     * confirmarlo enciende; con una que no, dice por qué y lo deja apagado. Apagar apaga y borra el
     * servidor aceptado, así que volver a encender vuelve a pedir el aviso.
     */
    data class SetRemoteEnabled(val enabled: Boolean) : RemoteModelIntent

    /** «Confirmar» del aviso de un envío sin confirmar: vuelve a abrir el aviso para la dirección guardada. */
    data object ReviewRemoteHost : RemoteModelIntent

    /** «Enviar a host:puerto», el botón del aviso: el único camino que enciende la función. */
    data object ConfirmRemoteHost : RemoteModelIntent

    /** «No enviar», o cerrar el aviso tocando fuera: no se escribe nada. */
    data object DismissRemoteDialog : RemoteModelIntent

    /** «Probar conexión», con lo que hay escrito en los dos campos. */
    data object ProbeRemote : RemoteModelIntent
}

/**
 * Los intents de «Avanzado / experimental». Van aparte para que el ViewModel los atienda en su propio
 * `when`: con ellos dentro, el de [SettingsIntent] pasaría del umbral de complejidad del proyecto, que es
 * de todo el proyecto y no se sube por una sección.
 */
sealed interface RemoteModelIntent : SettingsIntent

/**
 * Los intents del registro de fallos de Diagnóstico, aparte por lo mismo que [RemoteModelIntent]: el `when`
 * de [SettingsIntent] en el ViewModel no pasa del umbral de complejidad del proyecto.
 */
sealed interface FailureLogIntent : SettingsIntent

/**
 * Si los avisos de las sondas diferidas pueden llegar (`POST_NOTIFICATIONS`, API 33+).
 *
 * Cuatro estados y no un booleano, porque los tres «no» se arreglan de forma distinta y decir el que no
 * es hace creer que la aplicación hizo algo que no hizo (docs/00 P1): en la API 26–32 el permiso **no
 * existe** y no hay nada que conceder, denegado una vez se puede volver a pedir, y denegado dos veces
 * Android ya no pregunta y solo queda ir a los ajustes del sistema.
 */
enum class NotificationAccess {
    /** Por debajo de la API 33 no existe el permiso: los avisos llegan sin pedir nada. */
    NOT_NEEDED,

    /** Concedido. */
    GRANTED,

    /** No concedido, y Android deja volver a preguntar. */
    DENIED,

    /**
     * No concedido y Android ya no pregunta (dos negativas). Solo se sabe **después** de una negativa
     * en esta sesión: antes de pedirlo nada distingue «bloqueado» de «no se ha pedido», así que hasta
     * entonces la pantalla ofrece conceder y no manda a los ajustes del sistema.
     */
    BLOCKED,
}
