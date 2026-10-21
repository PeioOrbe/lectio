package app.lectio.domain

import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate

/**
 * Qué se está exportando (docs/03 §5). Los tres formatos tienen público distinto y no se sustituyen.
 */
enum class ExportFormat {
    /** `lectio-sessions.csv`: una fila por sesión, para abrir en una hoja de cálculo. */
    SESSIONS_CSV,

    /** `lectio-full.json`: el volcado completo. Es el de la copia de seguridad y el de restaurar. */
    FULL_JSON,

    /** `lectio-research-bundle.zip`: todas las tablas más el diccionario, para analizar en R o Python. */
    RESEARCH_BUNDLE,
}

/**
 * Quien sabe escribir una exportación. Lo implementa `:data:export`, que es el que lee las dos bases.
 *
 * Recibe el flujo ya abierto y **no lo cierra**: quien llama sabe si es un fichero de la carpeta de
 * exportaciones, un `content://` que eligió el usuario o un buffer de un test.
 */
interface DataExporter {
    suspend fun writeTo(
        out: OutputStream,
        format: ExportFormat,
    )
}

/**
 * La marca que la app deja de sus propias copias diarias: una lectura y una escritura sobre un dato
 * que el usuario no ve ni cambia.
 *
 * **No es un ajuste, y por eso no vive en `user_settings.pb`** sino en su propio fichero
 * (`DataStoreDailyExportMark`, `:core:datastore`). Dos motivos: `UserPreferences` es «la única
 * fuente de valores por defecto» de lo que el lector puede tocar (docs/03 §3) y esto no lo es; y
 * cada escritura de los ajustes emite en el `Flow` que observa Ajustes, así que anotar una copia
 * recompondría la pantalla sin que nada de ella hubiera cambiado.
 */
interface DailyExportMark {
    /**
     * Cuándo terminó bien la última exportación automática, o null si no ha habido ninguna.
     *
     * **`null` es «nunca», no el 1 de enero de 1970.** El almacén lo guarda con el has-bit de
     * `optional`, como las dos marcas del bloque 100 de `user_settings.proto`: un 0 es una fecha
     * válida, y una fecha inventada no se puede distinguir de una medida (docs/00 P1).
     *
     * **Solo se anota cuando termina bien.** Si se anotara al intentarlo, una exportación que falló
     * dejaría el día por copiado y la siguiente esperaría al día siguiente: se perdería un día entero
     * de datos creyendo que estaba a salvo.
     */
    suspend fun lastSuccessfulExportAt(): Instant?

    /**
     * Anota que hoy hay una copia completa. **Lo llama [RunDailyExport] y nadie más**, y solo desde la
     * rama de [DailyBackupOutcome.Copied]: el instante que se pasa aquí es siempre el
     * [DailyBackupOutcome.Copied.completedAt] que devolvió quien escribió los bytes, nunca el reloj
     * del caso de uso. Un intento que falló no produce ningún `Copied`, así que no tiene ningún
     * instante que anotar.
     *
     * La firma se queda en `Instant` y no pide la prueba como parámetro porque el contrato de «una
     * copia que falla no se anota» ya está fijado por un test del dominio que dobla este puerto; lo
     * que impide anotar un fallo es que el único camino hasta aquí sale de un `Copied`.
     */
    suspend fun recordSuccessfulExport(at: Instant)
}

/**
 * De dónde sale «hubo actividad» (docs/10 §24c): el histórico —`lectio.db` y, desde la fase 12, `strength.db`—.
 * Cada base tiene su fuente, y [LatestActivity] las junta: un día solo de gimnasio también tiene su copia diaria
 * (docs/09 G769).
 */
interface LastActivitySource {
    /**
     * El instante del último dato que el entrenamiento escribió en su base, o null si no hay
     * ninguno.
     *
     * Cuenta cualquier cosa que quede guardada, no solo una sesión terminada: una sonda respondida a
     * las 24 h es un dato nuevo aunque ese día no se haya leído nada. **No cuenta lo que llegó dentro
     * del APK** —el corpus curado se carga al arrancar— porque entonces una instalación recién hecha
     * no se podría distinguir de un día de entrenamiento, y [DailyExportDecision.NothingToExport]
     * dejaría de existir. Qué tablas se miran y cuáles no, en la implementación: la lista es una
     * decisión y está escrita ahí con su motivo, tabla por tabla.
     */
    suspend fun lastActivityAt(): Instant?
}

/**
 * Lo que la app recuerda de sus propias exportaciones automáticas.
 *
 * Son dos preguntas distintas y las contestan dos sitios distintos, de ahí las dos mitades: la marca
 * de la última copia es memoria de la app y vive en un DataStore ([DailyExportMark]); «hubo
 * actividad» se lee del histórico ([LastActivitySource]). Quien las junta es
 * [ComposedExportStateStore], que no sabe nada de ninguna de las dos.
 */
interface ExportStateStore :
    DailyExportMark,
    LastActivitySource

/**
 * Las dos mitades de [ExportStateStore] juntas. Sin lógica: si alguna vez tiene una, es que una de
 * las dos mitades estaba mal partida.
 */
class ComposedExportStateStore(
    private val mark: DailyExportMark,
    private val activity: LastActivitySource,
) : ExportStateStore {
    override suspend fun lastSuccessfulExportAt(): Instant? = mark.lastSuccessfulExportAt()

    override suspend fun recordSuccessfulExport(at: Instant) = mark.recordSuccessfulExport(at)

    override suspend fun lastActivityAt(): Instant? = activity.lastActivityAt()
}

/**
 * Qué salió de escribir la copia diaria (docs/03 §5.2). No hay booleano y no hay «hecho» a secas: una
 * copia que el lector cree hecha y no existe es peor que no tener ninguna (regla 3), así que los
 * cuatro casos se nombran y el que no escribió nada dice por qué.
 */
sealed interface DailyBackupOutcome {
    /**
     * Las dos formas de que hoy **haya** una copia completa en la carpeta, y las únicas que anotan la
     * marca. Están agrupadas en un tipo propio para que eso sea una comprobación del compilador y no
     * una lista de casos que alguien tenga que mantener al añadir el quinto.
     */
    sealed interface Copied : DailyBackupOutcome {
        /** El nombre con el que quedó el fichero, tal cual, no el que se pidió. */
        val displayName: String

        /** Cuándo acabó de escribirse. Es lo único que se anota como marca. */
        val completedAt: Instant
    }

    /** Se escribió ahora. [bytes] son los que pasaron de verdad por el flujo, no un tamaño estimado. */
    data class Written(
        override val displayName: String,
        override val completedAt: Instant,
        val bytes: Long,
    ) : Copied

    /**
     * Ya había un fichero de hoy y **no se ha tocado**. [completedAt] es la fecha que declara el
     * propio fichero, no el reloj de ahora: decir «copiado ahora mismo» de algo escrito esta mañana
     * sería inventar una medida.
     *
     * No se sobrescribe a propósito: truncar una copia buena y morir a mitad de la escritura es justo
     * el fallo que la copia diaria existe para evitar (docs/03 §5.2).
     */
    data class AlreadyThere(
        override val displayName: String,
        override val completedAt: Instant,
    ) : Copied

    /**
     * En esta versión de Android no hay copia diaria, y hay que **decirlo** (docs/03 §5.2): por debajo
     * de la API 29 no existe `RELATIVE_PATH` de MediaStore, escribir en `Documents/` pide
     * `WRITE_EXTERNAL_STORAGE` con `android:maxSdkVersion="28"` y el manifiesto no lo declara.
     * Lleva los dos números para que Ajustes pueda decir cuál es el móvil y cuál el mínimo sin
     * escribirlos otra vez.
     */
    data class NotSupported(
        val apiLevel: Int,
        val requiredApiLevel: Int,
    ) : DailyBackupOutcome

    /** No se pudo, con el motivo en las palabras de quien lo intentó. La marca no se toca. */
    data class Failed(
        val displayName: String,
        val reason: String,
    ) : DailyBackupOutcome
}

/**
 * Quien sabe dejar la copia diaria en la carpeta compartida (docs/03 §5.2): `Documents/Lectio/`, por
 * MediaStore. Lo implementa `:data:export`, que es el lado de Android; `:domain` decide **si toca**
 * (`DecideDailyExport`) y **qué** se escribe (el volcado de [ExportFormat.FULL_JSON]).
 *
 * El contenido llega como una lambda y no como un [ExportFormat] para que este puerto no tenga que
 * conocer al exportador: aquí solo se sabe abrir el sitio y cerrarlo bien.
 */
interface DailyBackupStore {
    /** La carpeta, para poder nombrarla en Ajustes sin volverla a escribir a mano. */
    val folder: String

    /**
     * Escribe la copia del día [day] —el día **local** de quien llama, que es quien sabe su zona— y
     * dice qué pasó.
     *
     * **No lanza por un fallo de escritura**: un fallo es [DailyBackupOutcome.Failed], porque quien
     * llama tiene que poder contarlo. Sí deja subir la cancelación de la corrutina, que no es un
     * fallo de la copia.
     *
     * [body] recibe el flujo abierto y **no lo cierra** (como [DataExporter.writeTo]); si [body]
     * lanza, no queda nada visible en la carpeta.
     *
     * **No cambia de dispatcher**: escribe en el hilo de quien llama, como [DataExporter]. Son
     * megabytes de entrada y salida, así que quien la llame tiene que estar ya en un hilo de fondo.
     */
    suspend fun write(
        day: LocalDate,
        body: suspend (OutputStream) -> Unit,
    ): DailyBackupOutcome

    companion object {
        /**
         * `lectio-full-AAAA-MM-DD.json` (docs/03 §5 y §5.2). El nombre lleva el día porque con el
         * nombre fijo de la exportación manual cada copia destruiría la anterior, y una escritura
         * cortada a medias dejaría el único fichero a medio escribir.
         *
         * `LocalDate.toString()` ya es ISO-8601 con el año en cuatro cifras y el mes y el día en dos.
         */
        fun fileNameFor(day: LocalDate): String = "lectio-full-$day.json"
    }
}

/**
 * Qué salió de restaurar una copia de seguridad (docs/03 §5).
 *
 * Lleva las tres cosas por separado porque significan cosas distintas y mezclarlas engañaría:
 * **escritas** es lo que la base no tenía, **saltadas** es lo que ya estaba —y no se ha tocado,
 * que es la promesa de que una restauración no pisa nada— y **avisos** es lo demás que hay que
 * contar: lo que se dejó fuera con su motivo, y lo que se escribió y no venía del fichero. Una
 * restauración que dice «listo» sin decir qué no entró es peor que una que falla.
 */
data class RestoreReport(
    /** Tabla → filas escritas. */
    val written: Map<String, Int>,
    /** Tabla → filas que ya estaban. No es un error: es lo normal al restaurar sobre datos. */
    val skipped: Map<String, Int>,
    /**
     * Lo que hay que contar de esta restauración, **como casos de un sellado y no como frases**: ver
     * [RestoreNotice]. Antes eran cadenas escritas en la capa de datos, y salían en español con la
     * interfaz en inglés.
     */
    val notices: List<RestoreNotice>,
) {
    val totalWritten: Int get() = written.values.sum()

    val totalSkipped: Int get() = skipped.values.sum()
}

/**
 * Quien sabe restaurar una copia. Lo implementa `:data:sessions`, que es el que escribe en las bases.
 *
 * Devuelve el informe o **falla con una excepción**: una restauración a medias deja la base peor que
 * antes, así que lo que escribe va en una transacción y lo que no se puede escribir no se escribe.
 */
interface DataImporter {
    suspend fun restore(json: String): RestoreReport
}

/**
 * Si el cuerpo de un texto está en el disco.
 *
 * Existe por una razón concreta (docs/03 §5.1): `lectio-full.json` **no lleva los cuerpos de los
 * textos**, que viven en `filesDir/texts/` y **el respaldo en la nube los deja fuera**: `backup_rules.xml` y
 * el `<cloud-backup>` de `data_extraction_rules.xml` excluyen los dos `texts/`. Solo viajan en la
 * transferencia entre dispositivos de Android 12+, que no los excluye porque no tiene el tope de
 * 25 MB. Restaurar solo con
 * el JSON deja filas de `text` cuyo `contentPath` apunta a un fichero que no está, y la biblioteca
 * enseñaría textos que no se pueden abrir. Quien restaura lo comprueba y lo dice.
 */
interface TextBodyStore {
    suspend fun hasBody(contentPath: String): Boolean
}
