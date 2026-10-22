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
 * | `book_quiz` | `createdAt`, `completedAt` | el cuestionario de un libro, que no es una sesión (fase 9) |
 * | `book_quiz_item` | `answeredAt` | la corrección de cada pregunta, con su propio instante |
 * | `bookmark` | `createdAt` | un marcador del lector cómodo (v12) |
 * | `highlight` | `createdAt`, `updatedAt` | un subrayado, y cambiarle el color o la nota (v12) |
 *
 * **Las cuatro últimas faltaban, y las cuatro dejaban un día sin copiar.** El cuestionario del libro
 * desde la fase 9: responderlo no escribe ninguna sesión, a propósito —no es una medida—, así que un día
 * en que solo se hizo eso no tenía «actividad». Y las marcas del lector cómodo (fase 11, G594), por lo
 * mismo: subrayar o escribir una nota sin pasar ninguna página no abre ninguna sesión. Son datos que no
 * se pueden rehacer, y la copia diaria existe para ellos tanto como para las sesiones. Quitar un marcador
 * o un subrayado **no** deja fecha —la fila se borra—, y es lo único de ellas que no se ve desde aquí.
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
 * **Y el coste, dicho sin adornos:** esto **lee nueve tablas enteras** con las consultas de exportación
 * que ya existían, porque en sus DAO no hay ninguna de `MAX`. Las cuatro de la tabla de arriba que llegaron
 * después ya entran con la suya (`lastWrittenAt`), que lee un solo valor; las nueve primeras se quedan como
 * estaban, porque cambiarlas no es de esta pieza. Con `lectio.db` de meses son miles de filas leídas una vez
 * al día, no en el bucle de nada. Si esto se llamara desde una pantalla, habría que escribir antes las
 * consultas que faltan.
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
        // Lo que no abre ninguna sesión: el cuestionario del libro y las marcas del lector cómodo. Cada DAO da
        // ya su máximo, nulos fuera; null si su tabla está vacía.
        stamps += lectio.bookQuizDao().lastWrittenAt()
        stamps += lectio.bookmarkDao().lastWrittenAt()
        stamps += lectio.highlightDao().lastWrittenAt()
        // `maxOrNull` de una lista vacía es null, y aquí null significa «no hay ningún dato»: no es un
        // cero ni el epoch (docs/00 P1). `DecideDailyExport` lo lee como «recién instalada».
        return stamps.filterNotNull().maxOrNull()
    }
}
