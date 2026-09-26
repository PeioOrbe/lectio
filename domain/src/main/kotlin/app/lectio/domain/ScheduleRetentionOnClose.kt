package app.lectio.domain

import kotlinx.coroutines.flow.first

/**
 * [ScheduleRetention] con el interruptor de Ajustes ya leído: **lo que hay que llamar al cerrar una
 * lectura** (docs/06 §7).
 *
 * Existe por lo que dice el KDoc de [RetentionSwitch.of]: las dos banderas del apagado se leen **una vez y
 * en un sitio**, porque leerlas al revés convertiría el apagado automático de la app (docs/10 §96d) en una
 * decisión del lector, y el resumen de la sesión en la que se cruza el umbral diría que fue él. Con la
 * lectura repartida por cada pantalla que cierre algo, ese error se puede cometer una vez por pantalla.
 *
 * **Vive en `:domain` desde el grupo 3 de la fase 7.** Nació en `:data:sessions` porque `:domain` no era de
 * aquella oleada, y se mueve aquí ahora por una razón de verdad y no por orden: **quien lo llama es una
 * pantalla**, y una pantalla depende de `:domain` y no de `:data` (docs/02 §2, guarda del build). No tiene
 * nada de Android, así que el traslado es literal; lo único que pierde es la anotación `@Inject`, que este
 * módulo no usa en ninguna pieza: se compone donde se usa, con los puertos que ya están en el grafo.
 *
 * **Dónde se llama, y por qué ahí.** La regla es una sola: **la programa quien escribe la comprensión
 * inmediata de la lectura, en la misma función que la escribe.** Hoy eso son dos sitios, porque la
 * escritura está en dos sitios:
 * - `ComprehensionViewModel.correct` para una sesión de un texto, que actualiza la fila `session`;
 * - `StepQuestionnaire.correct` para un paso de preguntas de una sesión con plan, que pasa por
 *   [ScoreStepQuestions] y deja la comprensión en el paso de lectura.
 *
 * No se metió dentro de quien puntúa, que era la otra salida, por dos motivos. El primero es que **no hay
 * un solo sitio donde meterla**: el camino de un texto no pasa por [ScoreStepQuestions] sino por
 * [ScoreAnswers], que no sabe si el texto es del corpus ni cuándo terminó la lectura —le faltan dos de los
 * cinco datos de [ClosedReading]—, así que «dentro de quien puntúa» habrían sido igualmente dos sitios, y
 * además dos capas. El segundo es el criterio que el proyecto ya sigue con lo análogo: [ApplySessionOutcome]
 * tampoco vive dentro de quien puntúa, es un caso de uso aparte al que llama la pantalla que cierra. La
 * diferencia con él, y por eso aquí no hay barrido, está más abajo.
 *
 * **Cuándo**: después de que la comprensión de la lectura esté escrita, nunca antes. La sonda depende de qué
 * conjunto se gastó, y ese dato no existe hasta que el cuestionario ha corregido; con el `questionSetId` a
 * null el plan sale [RetentionPlan.NothingToAsk] y la lectura se queda sin citas para siempre —esto es
 * idempotente por ventana, pero solo crea las que faltan de las que se **piden**—.
 *
 * **Lo que no hay, dicho en voz alta: no hay barrido.** [ApplyPendingOutcomes] recoge las sesiones cerradas
 * a las que nadie aplicó su ajuste, y por eso una llamada olvidada allí se recupera. Aquí no: una lectura
 * que se cierre sin pasar por esto no gana sus citas nunca, porque nada recorre después las lecturas sin
 * sonda, y a los dos días la ventana de 24 h ya no se puede poner bien —su origen es el fin de aquella
 * lectura—. La red que sustituye al barrido es un test por camino, y ninguno de los dos pasa sin la llamada.
 *
 * **Qué no hace**: no cierra la sesión, no escribe comprensión y no decide nada de la sonda. Todo eso es de
 * [ScheduleRetention] y de quien cierra; aquí solo se junta el [ClosedReading] que trae quien llama con el
 * estado del interruptor.
 */
class ScheduleRetentionOnClose(
    private val settings: SettingsRepository,
    private val schedule: ScheduleRetention,
) {
    suspend operator fun invoke(reading: ClosedReading): RetentionPlan {
        val preferences = settings.preferences.first()
        val switch = RetentionSwitch.of(
            enabled = preferences.deferredRetentionEnabled,
            autoDisabledAt = preferences.deferredRetentionAutoDisabledAt,
        )
        return schedule(reading, switch)
    }
}
