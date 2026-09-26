package app.lectio.data.sessions

import app.lectio.core.database.LectioDatabase
import app.lectio.domain.LastActivitySource
import java.time.Instant

/**
 * «Hubo actividad» leído de `lectio.db` (docs/10 §24c): el instante del último dato que el
 * entrenamiento escribió, o null si no hay ninguno.
 *
 * **Qué cuenta y qué no. Esto es una decisión, no una lista mecánica**, y de ella depende que un día
 * con actividad acabe copiado:
 *
 * | Tabla | Qué mira | Por qué |
 * |---|---|---|
 * | `session` | `startedAt`, `endedAt` | empezar y cerrar una sesión |
 * | `session_step` | `startedAt`, `completedAt` | un paso dentro de una sesión de varios días |
 * | `session_block` | `endedAt` | un fragmento guardado después, al retomar |
 * | `answer` | `answeredAt` | una sonda diferida respondida días más tarde |
 * | `retention_probe` | `notifiedAt`, `completedAt` | avisar y responder; **no** `scheduledFor` |
 * | `drill_result` | `completedAt` | una pasada de ejercicio |
 * | `fatigue_report` | `recordedAt` | la fatiga rellenada al acabar |
 * | `adaptive_update` | `recordedAt` | el barrido de pendientes puede correr otro día (G124) |
 * | `text` | `lastOpenedAt`, `removedAt`, y `importedAt` **solo si no es curado** | ver abajo |
 *
 * **`retention_probe.scheduledFor` queda fuera a propósito**: es una cita futura, un plan, no un dato
 * escrito hoy. Contarlo diría que hubo actividad mañana. La inserción de la sonda sí es de hoy, y va
 * con el cierre de su sesión, que ya se cuenta.
 *
 * **`text.importedAt` de un texto curado queda fuera, y es el caso que más importa**: los doce textos
 * del corpus se cargan al arrancar la app, así que contarlos haría que una instalación recién hecha
 * tuviera «actividad» del día de la instalación y `DailyExportDecision.NothingToExport` no pudiera
 * ocurrir nunca. Abrir uno (`lastOpenedAt`) sí es actividad del lector, y por eso ese campo sí cuenta
 * para todos.
 *
 * **Lo que esta pieza deliberadamente no mira, con su invariante:**
 * - `block_segment`, `interaction_event` y `presentation_sample` se escriben en la **misma
 *   transacción** que su fragmento (`SessionDao.saveBlock`, `saveStepBlock`), cuyo `endedAt` sí se
 *   mira; y `drill_trial`, en la de su `drill_result`. Leerlas sería leer decenas de miles de filas
 *   para obtener el mismo instante.
 * - `user_profile`, `level_progress` y `adaptive_state` **se siembran al instalar**, así que sus
 *   fechas dirían actividad el primer día; y lo que las cambia después siempre acompaña a un cierre de
 *   sesión o a una fila de `adaptive_update`, que sí se miran.
 * - `question_set.createdAt`: los conjuntos curados llegan con el APK, como los textos, y uno generado
 *   se crea dentro de la sesión que lo pide. El hueco que deja es una sesión que cruza la medianoche y
 *   genera sus preguntas ya pasada; ese día tiene además `session_step`, así que no se pierde.
 * - `text_segment` **no tiene ninguna fecha**: volver a trocear un texto sin tocar nada más no se
 *   puede ver desde aquí. Poder verlo sería añadir una columna, o sea otra versión del esquema, y eso
 *   no es de esta pieza. Dicho en voz alta porque es lo único que de verdad falta.
 *
 * **Y el coste, dicho sin adornos:** esto **lee las nueve tablas enteras** con las consultas de
 * exportación que ya existen, porque en los DAO no hay ninguna de `MAX`. Lo que lo sustituiría es una
 * consulta por tabla —`SELECT MAX(answeredAt) FROM answer`, y así— o una sola con `UNION ALL`; con
 * `lectio.db` de meses son miles de filas leídas una vez al día, no en el bucle de nada. Si esto se
 * llamara desde una pantalla, habría que escribir esas consultas antes.
 */
class RoomLastActivity(private val lectio: LectioDatabase) : LastActivitySource {
    override suspend fun lastActivityAt(): Instant? {
        val stamps = mutableListOf<Instant?>()
        lectio.sessionDao().allForExport().forEach {
            stamps += it.startedAt
            stamps += it.endedAt
        }
        lectio.sessionDao().allStepsForExport().forEach {
            stamps += it.startedAt
            stamps += it.completedAt
        }
        lectio.blockDao().allForExport().forEach { stamps += it.endedAt }
        lectio.answerDao().allForExport().forEach { stamps += it.answeredAt }
        lectio.retentionDao().allForExport().forEach {
            stamps += it.notifiedAt
            stamps += it.completedAt
        }
        lectio.drillDao().allForExport().forEach { stamps += it.completedAt }
        lectio.fatigueDao().allForExport().forEach { stamps += it.recordedAt }
        lectio.adaptiveDao().allUpdatesForExport().forEach { stamps += it.recordedAt }
        lectio.textDao().allForExport().forEach {
            // Lo que llegó dentro del APK no es actividad del lector; abrirlo o quitarlo sí.
            if (!it.isCurated) stamps += it.importedAt
            stamps += it.lastOpenedAt
            stamps += it.removedAt
        }
        // `maxOrNull` de una lista vacía es null, y aquí null significa «no hay ningún dato»: no es un
        // cero ni el epoch (docs/00 P1). `DecideDailyExport` lo lee como «recién instalada».
        return stamps.filterNotNull().maxOrNull()
    }
}
