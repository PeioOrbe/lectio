package app.lectio.domain

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TransferTestRecord
import java.time.Instant

/*
 * El calendario de las pruebas de transferencia (docs/08 §4.1, docs/10 §133d) y la regla del nivel 7
 * (docs/07 §6): cuándo toca cada prueba, contra qué se cuenta el «cada 10 sesiones» y qué es superar la
 * prueba que el nivel 7 exige. Todo lo de aquí es **función de lo que ya está guardado** y no se escribe
 * en ninguna columna: ni el calendario ni el veredicto del nivel 7 pueden contradecir a las filas,
 * porque salen de ellas cada vez. Es la misma razón por la que `transfer_test` no guarda cuántas
 * sesiones de entrenamiento había (docs/03 §2.9).
 */

/** «Cada 10 sesiones» de docs/08 §4.1: las pruebas 1 y 2, las que siguen la mejora de cerca. */
const val TRANSFER_EVERY_MAIN = 10

/** «Cada 20»: las pruebas 3 y 4, que miden lo que no puede cambiar tan rápido (docs/10 §133d). */
const val TRANSFER_EVERY_BROAD = 20

/**
 * Las cuatro pruebas **de lectura** de docs/08 §4.1, cada una con cada cuántas sesiones de
 * entrenamiento le toca.
 *
 * Las **5 y 6 de esa tabla no están aquí, y no es un olvido**: no son lecturas, son ventanas de
 * retención de estas mismas, y cada una tiene ya su sitio —la de 10 minutos, un paso con
 * `delayBucket = MIN_10` de la propia sesión (fase 6); la de 24 h, una sonda de `retention_probe`
 * (fase 7)—. Por eso `transfer_test.probe` es 1..4 y este enum tiene cuatro valores.
 *
 * [number] es lo que se guarda en esa columna, así que **no se renumera**: es un enum y no cuatro
 * enteros sueltos porque cada prueba decide tres cosas a la vez —cada cuánto toca, en qué modo se lee y
 * qué texto admite— y un `when` sobre él obliga a decidir las tres antes de añadir una quinta.
 */
// Los números son los que doc. 08 §4.1 le da a cada prueba, y son parte del dato: `transfer_test.probe`
// los guarda y el informe los enseña. Un nombre de constante por cada uno diría lo mismo dos veces.
@Suppress("MagicNumber")
enum class TransferProbe(
    val number: Int,
    val everySessions: Int,
) {
    /** 1. RSVP con texto nuevo: mejora **dentro** del formato entrenado. */
    RSVP_NEW_TEXT(1, TRANSFER_EVERY_MAIN),

    /**
     * 2. Texto convencional, una página normal: **que la mejora sale del formato**. Es el juez del
     * proyecto (docs/08 §4.1) y la que el nivel 7 exige ([TransferTests.levelSevenPassed]); la app no
     * dice cuál es la clave (docs/10 §134c), así que el número solo viaja en los datos.
     */
    CONVENTIONAL_TEXT(2, TRANSFER_EVERY_MAIN),

    /** 3. Texto nuevo de un género **no entrenado**: que la mejora no es específica del tema. */
    UNTRAINED_GENRE(3, TRANSFER_EVERY_BROAD),

    /** 4. Texto difícil: que aguanta bajo carga. */
    HARD_TEXT(4, TRANSFER_EVERY_BROAD),

    ;

    companion object {
        /**
         * La prueba con ese número guardado, o null si no es ninguna de las cuatro. Null es un caso
         * previsto y no un fallo: una fila que vuelve de un volcado de otra versión puede traer un
         * número que esta no conoce, y el calendario tiene que poder seguir contando las que sí conoce
         * en vez de estallar (la misma razón por la que `coherentWith` no es un `init`).
         */
        fun of(number: Int): TransferProbe? = entries.firstOrNull { it.number == number }
    }
}

/**
 * Las sesiones que cuentan como **entrenamiento** en el eje de docs/08 §4.1 y §4.3: las que planificó
 * quien entrena o el programa del nivel. La línea base, los experimentos y las propias pruebas de
 * transferencia no entrenan, así que no mueven el calendario.
 *
 * **Esta es la única casa del recuento** ([trainingSessionsIn] y [trainingSessionsBefore]), porque es a
 * la vez el eje del gráfico de §4.3 y el reloj del calendario: si el panel contara unas sesiones y el
 * calendario otras, el gráfico pondría una prueba en la sesión 23 y la app diría que toca a las 20. La
 * tarjeta del panel (`transferOf`) lee de aquí desde la fase 9 y ya no tiene su copia privada del par.
 * `BaselineRounds.contaminatedBetween` también lee el conjunto de aquí; allí la tanda de corrido no pesa,
 * porque pregunta **si** se entrenó entre dos medidas y no cuánto.
 *
 * El origen no basta desde la fase 11: una sesión del lector cómodo también es `FREE` y **no entrena**
 * (G578). Lo que decide si una sesión es entrenamiento es [isTraining], que mira las dos cosas.
 */
val TRAINING_SESSION_ORIGINS: Set<SessionOrigin> = setOf(SessionOrigin.FREE, SessionOrigin.LEVEL_PROGRAM)

/**
 * Si la sesión cuenta como **entrenamiento** en el eje de docs/08 §4.1 y §4.3: la planificó quien entrena o
 * el programa del nivel ([TRAINING_SESSION_ORIGINS]) y **no es una lectura en páginas**
 * ([ReadingMode.COMFORT], G578). Leer un libro a gusto no mueve el calendario de las pruebas de
 * transferencia ni contamina la línea base: sin esta segunda mitad, una tarde leyendo en páginas —una
 * sesión `FREE` por trozo— dispararía la ronda de las 10 sesiones y haría pasar por efecto de práctica lo
 * que no se entrenó.
 *
 * Es la única regla de las dos puertas ([trainingSessionsIn] y `BaselineRounds.contaminatedBetween`), para
 * que no puedan discrepar.
 */
val SessionRecord.isTraining: Boolean
    get() = plannedBy in TRAINING_SESSION_ORIGINS && mode != ReadingMode.COMFORT

/**
 * Cuántas sesiones de entrenamiento **cerradas** hay en [sessions] ([isTraining]: ni la línea base, ni los
 * experimentos, ni las pruebas, ni las lecturas en páginas), con **una tanda de lectura de corrido contada
 * como una sola**.
 *
 * Solo cerradas: una sesión abierta todavía puede abandonarse, y una prueba programada por una sesión a
 * medias se adelantaría a su hito.
 *
 * **Por tandas y no por filas** (fase 9). De corrido hay una sesión `FREE` por trozo —la sesión es la
 * unidad de medida y el trozo la del libro (docs/03 §2.3)—, así que contar filas haría de una tanda de
 * 150 trozos 150 sesiones de entrenamiento: una sola tanda dispararía la ronda que toca «cada 10
 * sesiones» (docs/08 §4.1) y estiraría el eje de §4.3 por el tamaño de los trozos y no por lo
 * entrenado. Las filas de una tanda comparten [SessionRecord.sittingId] y cuentan una vez; las que no lo
 * tienen —todas las anteriores a la v11 y todo lo que no se leyó encadenado— cuentan cada una, como
 * hasta ahora.
 *
 * Una tanda cuenta **en cuanto tiene un trozo cerrado**. Su último trozo puede quedarse abierto —salir
 * sin confirmar es el punto de guardado de siempre (G17)— y la tanda ya se entrenó: exigirlos todos
 * cerrados la dejaría fuera del recuento mientras esa fila siga abierta.
 */
fun trainingSessionsIn(sessions: List<SessionRecord>): Int = sessions
    .filter { !it.isOpen && it.isTraining }
    .distinctBy { it.sittingId ?: it.id }
    .size

/**
 * [trainingSessionsIn] de las sesiones que **empezaron antes de [at]**: el punto del eje de docs/08 §4.3
 * en que cae lo que pasó en [at]. Lo usan las dos cosas que colocan una prueba en ese eje —el calendario
 * ([TransferSchedule.doneIn]) y la tarjeta del panel (`transferOf`)—, y por eso está aquí y no en cada
 * una.
 *
 * Una tanda entra en cuanto uno de sus trozos cerrados empezó antes de [at], o sea, desde que empezó el
 * primero de ellos: una tanda no se parte en dos puntos del eje.
 */
fun trainingSessionsBefore(
    sessions: List<SessionRecord>,
    at: Instant,
): Int = trainingSessionsIn(sessions.filter { it.startedAt.isBefore(at) })

/**
 * Una prueba ya hecha, colocada en el eje: de qué número fue y **cuántas sesiones de entrenamiento
 * había cuando se hizo** (la función `trainingSessionsBefore`), que es lo que dice si cae antes o después
 * de un hito.
 *
 * Ese recuento no está guardado en ninguna parte (docs/03 §2.9) y se reconstruye de las sesiones cada
 * vez ([TransferSchedule.doneIn]), igual que lo hace la tarjeta del panel.
 */
data class DoneTransferTest(
    val probe: TransferProbe,
    val trainingSessionsBefore: Int,
)

/**
 * La ronda que toca: las pruebas pendientes de su hito, con el recuento de entrenamiento con el que se
 * decidió. Es **una sola sesión** con todas ellas (docs/08 §4.1: la ventana de 10 minutos va «dentro de
 * cada prueba»), y no una sesión por prueba: partirlas repartiría la misma ronda en dos momentos del
 * día, que es justo la variación que la condición de la hora de §4.2 quiere acotar.
 *
 * @property trainingSessions las sesiones de entrenamiento cerradas que hay ahora ([trainingSessionsIn]:
 *   una tanda de corrido cuenta una), que es el punto del eje de §4.3 en que se leerá esta ronda.
 */
data class TransferRound(
    val trainingSessions: Int,
    val probes: List<TransferProbe>,
) {
    init {
        require(probes.isNotEmpty()) { "una ronda sin pruebas no es una ronda: no hay ronda y se dice con null" }
        require(probes.distinct() == probes) { "una prueba no se hace dos veces en la misma ronda: $probes" }
    }
}

/**
 * Cuándo toca cada prueba (docs/08 §4.1, docs/10 §133d): las 1 y 2 cada [TRANSFER_EVERY_MAIN] sesiones
 * de entrenamiento y las 3 y 4 cada [TRANSFER_EVERY_BROAD].
 *
 * **Una ronda no se repite.** Lo que decide que una prueba está pendiente no es una fecha ni una
 * bandera, es que **no haya ninguna de su número desde su último hito**: con 24 sesiones cerradas, la 1
 * y la 2 ya se hicieron en la 20 y no vuelven hasta la 30, y la 3 y la 4 —con hito 20 también— tampoco.
 * Así la pregunta se puede hacer tantas veces como quiera la pantalla y siempre da lo mismo, y una
 * prueba que se saltó por falta de texto ([TransferPlan.Missing]) sigue pendiente en su hito siguiente
 * sin que nadie tenga que acordarse de ella.
 */
object TransferSchedule {
    /**
     * El hito vigente de [probe]: el múltiplo de su periodo que ya se pasó. 0 mientras no le toque
     * ninguna vez, que es lo que hace que la primera ronda sea la de las 10 sesiones y no la primera.
     */
    fun milestoneOf(
        probe: TransferProbe,
        trainingSessions: Int,
    ): Int = if (trainingSessions < probe.everySessions) {
        0
    } else {
        trainingSessions - trainingSessions % probe.everySessions
    }

    /** La ronda pendiente con [trainingSessions] cerradas y [done] hechas, o null si no toca ninguna. */
    fun due(
        trainingSessions: Int,
        done: List<DoneTransferTest>,
    ): TransferRound? {
        val probes = TransferProbe.entries.filter { probe ->
            val milestone = milestoneOf(probe, trainingSessions)
            milestone > 0 && done.none { it.probe == probe && it.trainingSessionsBefore >= milestone }
        }
        return probes.takeIf { it.isNotEmpty() }?.let { TransferRound(trainingSessions, it) }
    }

    /**
     * Las pruebas de [tests] colocadas en el eje con [sessions]: cada una con las sesiones de
     * entrenamiento cerradas que empezaron **antes** que la suya ([trainingSessionsBefore]), con la
     * misma cuenta que la tarjeta del panel.
     *
     * Una prueba cuya sesión no esté en [sessions] se deja fuera: sin su sesión no tiene fecha
     * —`transfer_test` no guarda ninguna a propósito— y no se puede colocar en el eje, así que contarla
     * en el hito 0 la daría por hecha desde el principio y taparía la ronda que sí toca.
     */
    fun doneIn(
        tests: List<TransferTestRecord>,
        sessions: List<SessionRecord>,
    ): List<DoneTransferTest> {
        val byId = sessions.associateBy { it.id }
        return tests.mapNotNull { test ->
            val at = byId[test.sessionId]?.startedAt
            val probe = TransferProbe.of(test.probe)
            if (at == null || probe == null) {
                null
            } else {
                DoneTransferTest(probe, trainingSessionsBefore(sessions, at))
            }
        }
    }

    /** [due] sobre las filas: el recuento de [trainingSessionsIn] y las pruebas de [doneIn]. */
    fun roundIn(
        sessions: List<SessionRecord>,
        tests: List<TransferTestRecord>,
    ): TransferRound? = due(trainingSessionsIn(sessions), doneIn(tests, sessions))
}

/**
 * Una prueba de transferencia vista desde su medida: el **paso de lectura** que la midió y la sesión de
 * ese paso. El resultado de una prueba no está en su fila sino en su paso (docs/03 §2.9), así que para
 * decir si se superó hay que traer las dos cosas.
 */
data class TransferReading(
    val session: SessionRecord,
    val step: SessionStepRecord,
)

/** Lo que el nivel 7 pregunta de las pruebas hechas (docs/07 §6). Función pura de las filas. */
object TransferTests {
    /**
     * Qué es «superar la prueba de transferencia» del nivel 7 (docs/07 §6; decidido al abrir la fase 8,
     * que es la primera vez que algún documento lo define): una prueba **número 2** —la de texto
     * convencional, el juez del proyecto— **medida** y dentro del análisis, con comprensión **bruta**
     * ≥ 0,80, que es la escala de todos los umbrales (docs/10 §175a).
     *
     * **No se lee de la tabla de niveles** aunque el 0,80 coincida con el umbral de las cinco sesiones
     * del propio nivel 7: son dos exigencias distintas que hoy valen lo mismo, y tomar una de la otra
     * haría que cambiar el criterio del nivel moviera en silencio lo que se le pide a la transferencia.
     */
    const val LEVEL_SEVEN_MIN_COMPREHENSION_RAW = 0.80

    /**
     * Si alguna de [tests] es la prueba que el nivel 7 exige, medida en [readings].
     *
     * Una prueba **sin medir no la supera**, y no por severidad: sin comprensión no hay nada que
     * comparar con el 0,80, y darla por superada abriría el nivel 8 con una lectura de la que solo se
     * sabe el tiempo (CLAUDE.md, regla 2). Con el corpus sin firmar (A5) ese es el caso de todas, y el
     * veredicto del nivel dice qué falta en lugar de abrirse.
     */
    fun levelSevenPassed(
        tests: List<TransferTestRecord>,
        readings: List<TransferReading>,
    ): Boolean {
        val passed = readings
            .filter { it.step.isMeasuredIn(it.session) }
            .filter { requireNotNull(it.step.comprehension) >= LEVEL_SEVEN_MIN_COMPREHENSION_RAW }
            .map { it.session.id to it.step.stepIndex }
            .toSet()
        return tests.any {
            TransferProbe.of(it.probe) == TransferProbe.CONVENTIONAL_TEXT && (it.sessionId to it.stepIndex) in passed
        }
    }
}

/**
 * Si la prueba de transferencia del nivel 7 está superada, leído de los puertos (docs/07 §6).
 *
 * Es la forma en que `LevelStatus` y `ApplySessionOutcome` pueden sustituir su
 * `TRANSFER_TEST_PASSED = false`: los dos tienen que decidir **lo mismo**, así que la regla es una
 * ([TransferTests.levelSevenPassed]) y lo único que esta clase añade es traer las filas. No guarda nada:
 * el veredicto se recalcula, como los de los demás criterios de nivel (`ObserveLevelStatus`).
 */
class TransferTestPassed(
    private val sessions: SessionRepository,
    private val transfers: TransferRepository,
) {
    /** El nivel 7 (docs/07 §6): una prueba 2 medida con comprensión bruta ≥ 0,80. */
    suspend fun levelSeven(): Boolean {
        val tests = transfers.all()
        return TransferTests.levelSevenPassed(tests, readingsOf(tests))
    }

    /**
     * Los pasos de las sesiones que tienen alguna prueba, con su sesión. Se piden por sesión y no por
     * paso porque una ronda lleva varias pruebas en la misma sesión (docs/08 §4.1) y así se lee una vez.
     */
    private suspend fun readingsOf(tests: List<TransferTestRecord>): List<TransferReading> = tests
        .map { it.sessionId }
        .distinct()
        .mapNotNull { sessions.get(it) }
        .flatMap { session -> sessions.stepsOf(session.id).map { TransferReading(session, it) } }
}
