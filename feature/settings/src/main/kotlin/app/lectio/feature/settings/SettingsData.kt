package app.lectio.feature.settings

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Build
import app.lectio.data.export.BackupRefusal
import app.lectio.data.sessions.BackupRefusedException
import app.lectio.domain.DailyBackupStore
import app.lectio.domain.DataExporter
import app.lectio.domain.DataImporter
import app.lectio.domain.ExportFormat
import app.lectio.domain.ExportStateStore
import app.lectio.domain.FailureLogReader
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.OutputStream
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lo que la sección «Datos» necesita y el ViewModel no puede hacer solo: escribir una exportación en el
 * `content://` que eligió el lector, leer de ahí un volcado y restaurarlo, y decir qué se sabe de la
 * copia diaria automática (docs/03 §5 y §5.2). Y, para Diagnóstico, leer el registro local de fallos
 * (docs/10 §30b).
 *
 * Es una interfaz para que el ViewModel se pruebe sin `ContentResolver` y sin las dos bases.
 *
 * **Ninguna lanza.** Un fallo es un [DataResult.Failed] y una copia que no se puede leer es
 * un [DataResult.Refused], porque quien llama tiene que poder contarlo: una excepción que sube desde
 * `viewModelScope` se lleva el proceso, y además un «no se pudo» sin motivo es justo lo que docs/08 §8
 * pide no decir. Lo que sí deja subir es la cancelación de la corrutina, que no es un fallo.
 */
internal interface SettingsData {
    /**
     * Qué se sabe de la copia diaria. [DailyBackupStatus.Unknown] si no se pudo leer la marca: «no lo
     * sé» no es «nunca» (docs/00 P1).
     */
    suspend fun dailyBackupStatus(): DailyBackupStatus

    /** Escribe [format] en [uri], el destino que eligió el lector. */
    suspend fun export(
        format: ExportFormat,
        uri: String,
    ): DataResult

    /** Restaura el volcado de [uri]. Devuelve el informe, el motivo del rechazo o el fallo. */
    suspend fun restore(uri: String): DataResult

    /**
     * El registro local de fallos de Diagnóstico (docs/10 §30b), entero, o null si no hay ninguno o no se
     * pudo leer: el puerto de `:domain` no distingue los dos casos. Solo trae instantes, etiquetas, tipos de
     * excepción y marcos de pila, nunca el mensaje de un fallo.
     */
    suspend fun failureLog(): String?
}

/**
 * [SettingsData] sobre Android: el `ContentResolver` para los dos `content://`, y los puertos de
 * `:domain` que ya existen —quien escribe las exportaciones, quien restaura, la marca de la copia
 * diaria y, para Diagnóstico, quien lee el registro de fallos—.
 *
 * El registro de fallos llega por su puerto, [FailureLogReader], y **no** por `FailureLog`, la clase de
 * `:data:sessions` que lo escribe: así esta pantalla no ensancha su dependencia de la capa de datos, que
 * el `build.gradle.kts` del módulo trata como deuda acotada a los dos tipos del rechazo de restaurar.
 *
 * **Aquí, y solo aquí, se nombra la capa de datos.** `BackupRefusal` vive en `:data:export` y la
 * excepción que lo transporta en `:data:sessions`, porque hoy `DataImporter.restore` lanza en vez de
 * devolver un sellado. El resto del módulo habla de [RestoreRefusal], que es de aquí, así que el día
 * que ese vocabulario suba a `:domain` lo que cambia es este fichero y dos líneas del `build.gradle.kts`.
 *
 * **Todo en [Dispatchers.IO]**: `DataExporter.writeTo` no cambia de hilo a propósito —son megabytes— y
 * `DataImporter.restore` abre una transacción sobre `lectio.db`.
 */
internal class AndroidSettingsData @Inject constructor(
    @param:ApplicationContext private val app: Context,
    private val exporter: DataExporter,
    private val importer: DataImporter,
    private val backups: DailyBackupStore,
    private val marks: ExportStateStore,
    private val failures: FailureLogReader,
) : SettingsData {
    private val resolver: ContentResolver get() = app.contentResolver

    /**
     * La versión de Android entra por `Build.VERSION.SDK_INT` y el corte por `Build.VERSION_CODES.Q`,
     * que es el mismo 29 que aplica quien escribe (`MediaStoreDailyBackup.MIN_SDK`, interno a
     * `:data:export`): por debajo de la 29 no existe `RELATIVE_PATH` de MediaStore, escribir en
     * `Documents/` pediría `WRITE_EXTERNAL_STORAGE` y el manifiesto no lo declara (docs/03 §5.2).
     *
     * **El número está en dos sitios**, y eso es lo que hay que arreglar cuando ese `MIN_SDK` deje de ser
     * interno: aquí solo se puede *preguntar* si habría copia, porque preguntárselo a quien escribe
     * significaría escribirla.
     */
    @Suppress("TooGenericExceptionCaught") // el contrato es por el efecto: leer la marca no puede lanzar
    override suspend fun dailyBackupStatus(): DailyBackupStatus = try {
        DailyBackupStatus.Known(
            folder = backups.folder,
            writable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
            lastAt = marks.lastSuccessfulExportAt(),
        )
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (ignored: Exception) {
        // No se pudo leer la marca: se dice que no se sabe, que no es lo mismo que decir «nunca».
        DailyBackupStatus.Unknown
    }

    @Suppress("TooGenericExceptionCaught") // ver el KDoc de SettingsData: nada puede salir como excepción
    override suspend fun export(
        format: ExportFormat,
        uri: String,
    ): DataResult = withContext(Dispatchers.IO) {
        try {
            val out = openOutput(uri)
            if (out == null) {
                DataResult.Failed(DataOperation.Exporting(format), detail = null)
            } else {
                // `writeTo` no cierra el flujo: lo cierra quien lo abrió, que es este `use`.
                out.use { exporter.writeTo(it, format) }
                DataResult.Exported(format)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            DataResult.Failed(DataOperation.Exporting(format), failure.message)
        }
    }

    @Suppress("TooGenericExceptionCaught") // ver el KDoc de SettingsData: nada puede salir como excepción
    override suspend fun restore(uri: String): DataResult = withContext(Dispatchers.IO) {
        try {
            val json = readText(uri)
            if (json == null) {
                DataResult.Failed(DataOperation.Restoring, detail = null)
            } else {
                DataResult.Restored(importer.restore(json))
            }
        } catch (refused: BackupRefusedException) {
            DataResult.Refused(uiRefusal(refused.refusal))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            DataResult.Failed(DataOperation.Restoring, failure.message)
        }
    }

    /**
     * En [Dispatchers.IO] aunque el puerto ya cambie de hilo: el registro puede ocupar 128 KiB, y lo que
     * este fichero promete es que nada de «Datos» ni de Diagnóstico lee el disco en el hilo principal.
     * Si el puerto lanzara pese a su contrato, sale null —«no hay nada que enseñar»— y no una excepción.
     */
    @Suppress("TooGenericExceptionCaught") // ver el KDoc de SettingsData: nada puede salir como excepción
    override suspend fun failureLog(): String? = withContext(Dispatchers.IO) {
        try {
            failures.read()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (ignored: Exception) {
            null
        }
    }

    /**
     * El flujo de escritura, o null si el proveedor no lo da.
     *
     * `"wt"` y no `"w"`: `w` no promete truncar, así que sobre un fichero que ya existía —el lector puede
     * elegir uno en el selector— quedarían al final los bytes de la exportación anterior y el JSON no
     * sería válido. El modo `wt` no es obligatorio para un proveedor, y por eso hay vuelta atrás.
     */
    private fun openOutput(uri: String): OutputStream? {
        val parsed = Uri.parse(uri)
        return try {
            resolver.openOutputStream(parsed, "wt")
        } catch (ignored: IllegalArgumentException) {
            // el proveedor no entiende «wt»; con `w` el fichero recién creado por el selector está vacío
            resolver.openOutputStream(parsed)
        } catch (ignored: UnsupportedOperationException) {
            resolver.openOutputStream(parsed)
        }
    }

    /**
     * El volcado entero como texto, o null si el proveedor no da el fichero.
     *
     * Entero en memoria porque es lo que pide `DataImporter.restore(json)`, y leerlo por trozos no
     * cambiaría nada: `FullJsonReader` necesita el árbol completo para saber si el fichero es un volcado.
     */
    private fun readText(uri: String): String? =
        resolver.openInputStream(Uri.parse(uri))?.use { it.bufferedReader(Charsets.UTF_8).readText() }

    /**
     * `BackupRefusal` traído a esta pantalla. Recibe el motivo **por parámetro** y no como receptor para
     * que las dos ramas con datos puedan leer sus campos: una propiedad pública de otro módulo no admite
     * conversión inteligente, y un local sí.
     */
    private fun uiRefusal(refusal: BackupRefusal): RestoreRefusal = when (refusal) {
        BackupRefusal.NotABackup -> RestoreRefusal.NotABackup
        is BackupRefusal.WrongSchema -> RestoreRefusal.WrongSchema(refusal.fileVersion, refusal.appVersion)
        is BackupRefusal.BrokenTable -> RestoreRefusal.BrokenTable(refusal.table, refusal.detail)
    }
}

/**
 * Los nombres y los tipos con los que se ofrece cada exportación al selector del sistema (docs/03 §5).
 *
 * **Los tres nombres son los de la tabla de docs/03 §5, sin fecha**: son los de la exportación que se
 * pide a mano, donde el lector elige el destino y no hay nada que pisar. El que lleva el día es el de la
 * copia automática (`lectio-full-AAAA-MM-DD.json`), y mezclarlos haría creer que este fichero es una de
 * ellas.
 *
 * El nombre es una **sugerencia**: el selector puede cambiarlo, y quien escribe no lo vuelve a leer.
 */
internal object ExportFiles {
    fun suggestedName(format: ExportFormat): String = when (format) {
        ExportFormat.SESSIONS_CSV -> "lectio-sessions.csv"
        ExportFormat.FULL_JSON -> "lectio-full.json"
        ExportFormat.RESEARCH_BUNDLE -> "lectio-research-bundle.zip"
    }

    fun mimeType(format: ExportFormat): String = when (format) {
        ExportFormat.SESSIONS_CSV -> "text/csv"
        ExportFormat.FULL_JSON -> "application/json"
        ExportFormat.RESEARCH_BUNDLE -> "application/zip"
    }

    /**
     * Lo que el selector acepta al elegir un volcado para restaurar: `application/json` en lugar de
     * cualquier tipo, y además `application/octet-stream`, porque hay proveedores —y gestores de
     * ficheros— que sirven un `.json` sin tipo declarado; sin ese segundo, el fichero aparecería en gris
     * y no se podría elegir.
     */
    val RESTORE_TYPES = arrayOf("application/json", "application/octet-stream")
}
