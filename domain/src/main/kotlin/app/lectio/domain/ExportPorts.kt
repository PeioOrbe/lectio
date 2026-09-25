package app.lectio.domain

import java.io.OutputStream
import java.time.Instant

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
 * Lo que la app recuerda de sus propias exportaciones automáticas.
 *
 * Es un puerto y no un ajuste porque no lo toca el usuario: son dos marcas de tiempo internas. Dónde
 * vivan —los ajustes Proto, un fichero— lo decide la capa de datos.
 */
interface ExportStateStore {
    /**
     * Cuándo terminó bien la última exportación automática, o null si no ha habido ninguna.
     *
     * **Solo se anota cuando termina bien.** Si se anotara al intentarlo, una exportación que falló
     * dejaría el día por copiado y la siguiente esperaría al día siguiente: se perdería un día entero
     * de datos creyendo que estaba a salvo.
     */
    suspend fun lastSuccessfulExportAt(): Instant?

    suspend fun recordSuccessfulExport(at: Instant)

    /**
     * El instante del último dato que se escribió en `lectio.db`, o null si no hay ninguno.
     *
     * Es lo que decide si «hubo actividad» (docs/10 §24c). Cuenta cualquier cosa que quede guardada,
     * no solo una sesión terminada: una sonda respondida a las 24 h es un dato nuevo aunque ese día
     * no se haya leído nada.
     */
    suspend fun lastActivityAt(): Instant?
}

/**
 * Qué salió de restaurar una copia de seguridad (docs/03 §5).
 *
 * Lleva las tres cosas por separado porque significan cosas distintas y mezclarlas engañaría:
 * **escritas** es lo que la base no tenía, **saltadas** es lo que ya estaba —y no se ha tocado,
 * que es la promesa de que una restauración no pisa nada— y **avisos** es lo que se dejó fuera a
 * propósito, con su motivo. Una restauración que dice «listo» sin decir qué no entró es peor que
 * una que falla.
 */
data class RestoreReport(
    /** Tabla → filas escritas. */
    val written: Map<String, Int>,
    /** Tabla → filas que ya estaban. No es un error: es lo normal al restaurar sobre datos. */
    val skipped: Map<String, Int>,
    /** Lo que se dejó fuera con su motivo, en las palabras de quien lo decidió. */
    val warnings: List<String>,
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
