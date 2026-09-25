package app.lectio.domain

import app.lectio.core.model.DelayBucket
import app.lectio.core.model.RetentionProbeRecord
import java.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * Qué pasó al cerrar o al avisar una sonda. **No es `Unit` ni `Boolean` a propósito.**
 *
 * Las dos escrituras son condicionales: `markCompleted` solo escribe si `completedAt` seguía nulo —una
 * respuesta no se pisa con otra, porque la segunda ya no mediría retención sino la prueba anterior— y
 * `markNotified`, si `notifiedAt` lo seguía. El número de filas cambiadas es entonces el **único** dato
 * que distingue «la he cerrado yo» de «ya estaba cerrada», y hasta la fase 7 el repositorio lo tiraba:
 * quien respondía una sonda no sabía si lo que acababa de puntuar se guardó, y un `Worker` que despierta
 * dos veces no sabía si el aviso ya salió, así que volvería a avisar de una prueba que la app pide una
 * vez y no insiste (docs/06 §7).
 *
 * Un enum y no un `Boolean` porque un `true` suelto no dice cuál de los dos casos es sin ir a leer la
 * firma, y quien lo lee está a punto de decidir si enseña un resultado como recién medido.
 */
enum class ProbeWriteOutcome {
    /** La escritura prendió: esta llamada es la que cerró o avisó la sonda. */
    APPLIED,

    /**
     * No prendió, y la fila **no** se ha tocado: ya estaba cerrada o ya se había avisado.
     *
     * También es lo que sale de una sonda que no existe. Room no distingue los dos casos —los dos
     * cambian cero filas— y este enum tampoco finge distinguirlos.
     */
    ALREADY_DONE,
    ;

    companion object {
        /**
         * Traduce las filas cambiadas por un `UPDATE … WHERE … IS NULL`. Está aquí, junto al enum, para
         * que la traducción no se escriba una vez por repositorio y se separen.
         *
         * `> 0` y no `== 1`: las dos consultas filtran por clave primaria, así que más de una fila sería
         * imposible, y comprobarlo aquí convertiría un fallo del esquema en un tranquilo [ALREADY_DONE].
         */
        fun ofChangedRows(rows: Int): ProbeWriteOutcome = if (rows > 0) APPLIED else ALREADY_DONE
    }
}

/**
 * Lo que salió de una sonda **respondida**, en las dos únicas formas en que puede salir.
 *
 * Existe por un fallo de P1 que tenía esta fase: la consulta de la curva descartaba las filas con
 * `score IS NULL`, y una sonda respondida sin nada que puntuar se caía de la tarjeta por los dos lados
 * —no estaba en la curva, y tampoco en el recuento de las que quedaron sin responder, porque sí se
 * respondió—. Lo que no se midió se dice «sin medir» (docs/00 P1), y una medida que desaparece de la
 * pantalla no se dice de ninguna manera.
 *
 * **Es un sellado y no un `Double?`** porque un nulo se pierde con un `mapNotNull` sin que nada avise,
 * mientras que un `when` sobre esto obliga a escribir la rama de [Unscored] para compilar. Quien pinta
 * la curva de olvido (docs/07 §8.2) pinta los [Measured] y **tiene que decir algo** de los [Unscored]:
 * de eso responde el tipo, no el KDoc.
 *
 * Lo que **no** hace: agrupar. El grupo de un punto —su ventana y si llegó fuera de plazo— sale de
 * `RetentionWindows.classify`, que lee `scheduledFor` y `completedAt` de [probe]; aquí solo está el
 * «¿midió algo?». Y tampoco corrige por azar: [Measured.score] es la comprensión **bruta** de la fila
 * (docs/04 §7.1), la misma escala que `session.comprehension`.
 */
sealed interface RetentionCurvePoint {
    /** La fila entera: de ella salen la ventana, la cita y el `completedAt` del retraso efectivo. */
    val probe: RetentionProbeRecord

    /** Se respondió y salió una comprensión bruta, 0..1 (docs/04 §7.1). */
    data class Measured(
        override val probe: RetentionProbeRecord,
        val score: Double,
    ) : RetentionCurvePoint

    /**
     * Se respondió y **no salió nada que puntuar**: `completedAt` puesto y `score` nulo, que la entidad
     * documenta como un caso real y no como una incoherencia. Es «sin medir» y **no un cero**
     * (docs/00 P1), así que no tiene número: si lo tuviera, alguien lo pintaría.
     */
    data class Unscored(override val probe: RetentionProbeRecord) : RetentionCurvePoint

    companion object {
        /**
         * Clasifica una fila respondida. Está aquí, junto al tipo, para que Room y los dobles de los
         * tests no puedan clasificar distinto, como [ProbeWriteOutcome.ofChangedRows].
         *
         * @throws IllegalArgumentException si la sonda no está respondida. Una sonda sin `completedAt`
         * no es un punto de la curva ni uno «sin medir»: es una cita a la que nadie ha acudido, y
         * llamarla punto la contaría como una medida que no existe (docs/06 §7).
         */
        fun of(probe: RetentionProbeRecord): RetentionCurvePoint {
            require(probe.completedAt != null) {
                "la sonda ${probe.id} no está respondida: sin completedAt no hay punto que enseñar"
            }
            val score = probe.score
            return if (score != null) Measured(probe, score) else Unscored(probe)
        }
    }
}

/**
 * Una sonda **cuya cita ya pasó**, y qué fue de ella. Es la vista con la que se cuentan las omisiones
 * del umbral de tres de docs/10 §96d.
 *
 * Existe por lo que tenía roto la fase 7 antes de arreglarla: la consulta del historial no filtraba por
 * tiempo, así que las tres sondas que una tarde de lectura acaba de programar —citas de mañana y de la
 * semana que viene, todas sin responder— salían como las tres últimas del historial, y un contador
 * ingenuo apagaba las pruebas diferidas el mismo día por tres citas que aún no habían llegado. Ahora
 * hay dos guardas: la consulta solo devuelve citas cumplidas ([RetentionRepository.elapsedProbes]) y
 * [of] **se niega** a clasificar una que no lo esté.
 *
 * **Tres casos y no un `Boolean`**, porque solo uno de ellos es una omisión del lector:
 * - [Answered]: acudió. Rompe la racha, con puntuación o sin ella.
 * - [Skipped]: se le avisó y no acudió. **Esta es la omisión** de §96d.
 * - [NeverNotified]: la cita pasó y nadie avisó. Dice algo de la app, no del lector.
 *
 * El tercero no es teórico: de fábrica no hay hora de aviso
 * (`UserPreferences.deferredRetentionNotificationHour` es null, docs/10 §141b), así que hoy **ninguna
 * fila lleva `notifiedAt`** y todas las citas cumplidas son [NeverNotified]. Un contador que no
 * distinguiera apagaría el sistema solo antes de que existiera una sola notificación. Se dice en voz
 * alta lo que eso implica: mientras no haya hora de aviso, el apagado automático de §96d **no puede
 * dispararse**, y eso es consecuencia de la decisión de §141b, no un olvido.
 *
 * Lo que aquí **no** se decide, porque es del caso de uso que cuente (oleada siguiente): si un
 * [NeverNotified] entre dos [Skipped] rompe la racha o se salta. Por eso la lista los trae en vez de
 * esconderlos en el `WHERE`.
 */
sealed interface ElapsedProbe {
    /** La fila entera: la ventana, la cita, el aviso y lo que se respondió. */
    val probe: RetentionProbeRecord

    /**
     * Se respondió. **También cuando no midió nada**: una sonda respondida sin puntuación la hizo el
     * lector igual, y lo que no midió es la prueba, no él (docs/00 P1). Lo que se midió o no lo dice
     * [RetentionCurvePoint], que es la otra pregunta y no esta.
     */
    data class Answered(override val probe: RetentionProbeRecord) : ElapsedProbe

    /**
     * Se avisó, la cita pasó y sigue sin responder: la **única** omisión del lector de las tres.
     *
     * Y sigue sin ser un fallo suyo: nada la guarda como cero (docs/06 §7), y el apagado de §96d es la
     * consecuencia de no responderlas, no su penalización.
     */
    data class Skipped(override val probe: RetentionProbeRecord) : ElapsedProbe

    /**
     * La cita pasó, nunca se avisó y nadie la respondió. **No es una omisión**: el lector no puede
     * saltarse una prueba que nadie le pidió.
     */
    data class NeverNotified(override val probe: RetentionProbeRecord) : ElapsedProbe

    companion object {
        /**
         * Clasifica una fila cuya cita ya venció. Junto al tipo, para que Room y los dobles de los
         * tests no puedan clasificar distinto.
         *
         * @throws IllegalArgumentException si la cita no ha llegado a [asOf]. Es la guarda que hace
         * imposible el fallo de origen: aunque alguien escribiera una consulta sin filtro de tiempo,
         * una cita pendiente no puede convertirse aquí en un [Skipped].
         */
        fun of(
            probe: RetentionProbeRecord,
            asOf: Instant,
        ): ElapsedProbe {
            require(!probe.scheduledFor.isAfter(asOf)) {
                "la cita de ${probe.id} es ${probe.scheduledFor} y a $asOf todavía no ha llegado: " +
                    "una cita pendiente no es una omisión (docs/10 §96d)"
            }
            return when {
                probe.completedAt != null -> Answered(probe)
                probe.notifiedAt != null -> Skipped(probe)
                else -> NeverNotified(probe)
            }
        }
    }
}

/**
 * Las filas de `retention_probe` (docs/03 §2.5), vistas desde el dominio.
 *
 * La tabla es la **fuente de la verdad** de una prueba diferida, y la cola del sistema
 * ([RetentionScheduler]) solo una copia de trabajo: la cola no se respalda —la de otro móvil no
 * significa nada en este— y se vuelve a poner desde estas filas, que sí viajan.
 *
 * **Ninguna consulta de aquí escribe un cero por una sonda que se saltó** (docs/06 §7): «pendiente» es
 * `completedAt == null`, y una sonda sin responder no es un fallo, es una sonda sin responder.
 */
interface RetentionRepository {
    /**
     * Guarda la cita, y **se traga la sonda repetida sin tocar la que hay**: si ya existe una de esa
     * sesión y esa ventana, esto no hace nada y **no falla**.
     *
     * Antes decía lo contrario —«falla si ya hay una»—, y era mentira: el índice único de
     * `(originSessionId, delayBucket)` sí rechaza la segunda, pero eso es la garantía funcionando, no un
     * error de la app. Quien programa mira antes con la sonda de esa ventana e inserta después, y esa
     * pareja **no es atómica**: si dos cierres de la misma sesión se cruzan —la app muere entre escribir
     * la fila y volver—, el segundo choca contra el índice, y lo que ese choque significa es «ya
     * estaba», que es exactamente lo que se quería (docs/03 §2.5).
     *
     * **Por qué no se pone a fallar**, para que nadie lo «arregle» mañana: dejar subir el choque
     * convertiría un cierre repetido en un fallo visible de la app, y la alternativa de pisar la fila
     * —un `REPLACE`— borraría el `completedAt` y el `score` de una sonda que quizá ya se respondió, y la
     * curva de olvido perdería un punto medido. Lo que **no** se traga es ningún otro fallo de la base.
     */
    suspend fun save(probe: RetentionProbeRecord)

    suspend fun get(id: String): RetentionProbeRecord?

    suspend fun probesOf(sessionId: String): List<RetentionProbeRecord>

    /** Las que tocaban antes de [now] y nadie ha respondido. */
    suspend fun due(now: Instant): List<RetentionProbeRecord>

    /** Todas las que siguen sin responder, hayan vencido o no: con esto se repone la cola. */
    suspend fun pending(): List<RetentionProbeRecord>

    /**
     * Lo mismo que [pending], en vivo: para la tarjeta que ofrece responder una sonda que ya venció.
     *
     * **Sin parámetro de tiempo**, a diferencia de [due]: un `Flow` vive abierto mientras la pantalla lo
     * mire, y un `now` fijado al suscribirse envejecería sin que la consulta se volviera a ejecutar, así
     * que las sondas se harían visibles tarde. Quien lo pinta compara con su reloj.
     */
    fun observePending(): Flow<List<RetentionProbeRecord>>

    /**
     * Los puntos diferidos de la curva de olvido (docs/07 §8.2), el más reciente primero: las sondas
     * **respondidas** de sesiones que entran en el análisis, **hayan medido algo o no**.
     *
     * Las que no midieron vienen como [RetentionCurvePoint.Unscored] en vez de quedarse fuera de la
     * consulta, que es como estaban: una sonda respondida sin nada que puntuar no aparecía ni aquí ni en
     * el recuento de las no respondidas, y desaparecía de la tarjeta sin que nadie dijera «sin medir»
     * (docs/00 P1). El sellado es lo que impide volver a perderla: la curva se pinta con los
     * [RetentionCurvePoint.Measured] y el `when` no compila sin la otra rama.
     *
     * Una fila por sonda y no una media por ventana. El motivo es docs/06 §7: una sonda de 24 h
     * respondida a las 40 h se agrupa aparte, y eso se decide con el retraso efectivo, que sale de
     * `RetentionWindows.classify` y no de SQL. Quien pinta la curva junta estos puntos con el de la
     * ventana inmediata, que **no está en esta tabla**: vive en `answer`, con el `stepIndex` de la
     * lectura por la que pregunta.
     *
     * Deja fuera las sesiones excluidas del análisis, por el criterio de docs/09 G57: ese campo
     * significa «esta no entra en las series que se analizan», y si entrara en la curva no significaría
     * eso. Para contar omisiones, que es lo contrario, está [elapsedProbes].
     */
    fun observeCurvePoints(): Flow<List<RetentionCurvePoint>>

    /**
     * Las [limit] sondas **cuya cita ya había llegado a [asOf]**, la más reciente primero, respondidas y
     * sin responder, clasificadas por [ElapsedProbe].
     *
     * Sustituye a un `history(limit)` que ordenaba por la cita y **no filtraba por tiempo**: las tres
     * citas que una tarde de lectura acababa de programar salían como las tres últimas, todas sin
     * responder, y quien contara omisiones con eso apagaría las pruebas diferidas el mismo día (docs/10
     * §96d). El filtro está en el `WHERE` y no en el KDoc, y [ElapsedProbe.of] lo vuelve a comprobar.
     *
     * **Una función y no dos.** La otra salida era partirla en «con filtro» y «sin filtro» con nombres
     * que no se confundan, y se descarta porque la segunda no tendría a quién servir: lo que se puede
     * responder ahora son [due] y [observePending], y la tabla entera es de la exportación (docs/03 §5).
     * Una segunda función solo añadiría la que se puede usar mal, y una tercera consulta con instante al
     * lado de [due] es justo la confusión que hay que evitar.
     *
     * **No es [due]**, que es la otra consulta con un instante: [due] da lo que se puede responder ahora
     * —vencidas y **sin responder**, la más antigua primero— y esto da lo que ya se pidió, respondido o
     * no, de lo más reciente hacia atrás, que es el orden en el que se lee una racha.
     *
     * **[asOf] lo pone quien llama**, y es `suspend` y no `Flow` por lo mismo que [due]: un instante
     * fijado al suscribirse envejecería sin que la consulta se volviera a ejecutar.
     *
     * **[since] acota el recuento** y es lo que hace reversible el apagado de §96d: al volver a
     * encender las sondas, `UserPreferences.deferredRetentionSkipsCountedFrom` guarda desde cuándo
     * cuentan, y sin acotar la racha derivada de las filas viejas seguiría valiendo tres y se apagarían
     * otra vez en la siguiente sonda. `null` es «desde el principio», que es el valor de fábrica.
     * Compara contra la **cita** y la incluye (`scheduledFor >= since`), no contra el aviso: la cita es
     * lo que ordena la racha —«seguidas» es el orden en que se pidieron— y una sonda sin avisar no
     * tiene fecha de aviso con la que comparar.
     *
     * **No filtra por `excludedFromAnalysis`**, al contrario que [observeCurvePoints]: una sonda de una
     * sesión excluida del análisis se pidió igual, y si se saltó es una omisión igual. El filtro de G57
     * es de las series que se analizan, y contar omisiones no es analizar el olvido.
     *
     * Acotado porque ningún uso necesita la tabla entera —el umbral mira tres— y la exportación tiene su
     * propia consulta (docs/03 §5). [limit] tiene que ser positivo: en SQLite `LIMIT -1` son **todas**.
     */
    suspend fun elapsedProbes(
        asOf: Instant,
        since: Instant?,
        limit: Int,
    ): List<ElapsedProbe>

    /**
     * Deja constancia de que se avisó, **solo si no se había avisado ya**. El resultado dice cuál de las
     * dos cosas pasó, y quien avisa tiene que mirarlo: la app pide una prueba una vez y no insiste
     * (docs/06 §7), así que un [ProbeWriteOutcome.ALREADY_DONE] es «no vuelvas a notificar».
     */
    suspend fun markNotified(
        id: String,
        at: Instant,
    ): ProbeWriteOutcome

    /**
     * Cierra la sonda con lo que salió, **solo si seguía sin responder**, y dice si esta llamada es la
     * que la cerró.
     *
     * [score] es nulable a propósito: una sonda que se respondió sin que nada puntuara se cierra **sin**
     * puntuación, y eso es «sin medir» y no un cero (docs/00 P1). Por ahí sale el
     * [RetentionCurvePoint.Unscored] de la curva.
     *
     * El resultado importa porque la alternativa es enseñar como recién medido algo que no se guardó:
     * con [ProbeWriteOutcome.ALREADY_DONE] la fila conserva la respuesta anterior, y lo que el lector
     * acaba de contestar **no** es lo que hay en la base.
     */
    suspend fun markCompleted(
        id: String,
        at: Instant,
        score: Double?,
    ): ProbeWriteOutcome
}

/**
 * Poner y quitar la cita de una sonda en la cola del sistema. Lo implementa `:data:sessions` con
 * WorkManager; el puerto está aquí para que `:domain` no nombre a `androidx.work` (regla 1).
 *
 * **Idempotente por contrato**: programar dos veces la misma sonda deja una sola cita. Quien lo
 * implemente tiene que usar el identificador de la sonda como nombre único del trabajo, porque el
 * cierre de una sesión se puede repetir —la app muere entre escribir la fila y volver— y dos citas
 * darían dos avisos por una sola lectura.
 */
interface RetentionScheduler {
    suspend fun schedule(
        probeId: String,
        bucket: DelayBucket,
        at: Instant,
    )

    suspend fun cancel(probeId: String)
}
