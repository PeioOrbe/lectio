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
