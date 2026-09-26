package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.lectio.core.model.DelayBucket
import java.time.Instant

/**
 * Una prueba de retención diferida (docs/03 §2.5, docs/06 §7): qué preguntas hay que volver a hacer,
 * cuándo, sobre qué se leyó y qué salió. Nace en la **v8** (fase 7), no en la v7, que es
 * `drill_result` (fase 6).
 *
 * De las cuatro ventanas de docs/06 §7 la fase 7 llena dos, [DelayBucket.HOURS_24] y
 * [DelayBucket.DAYS_7]. La de 10 minutos no se implementa: su bloque anfitrión —el 9 de docs/07
 * §7.1— se fue a la fase 6 con la sesión de varios bloques. Y la inmediata no pasa por aquí: se
 * responde al terminar el bloque y vive en `answer`, con `delayBucket = IMMEDIATE` y el `stepIndex`
 * de la lectura por la que pregunta. **No** en `session.retentionImmediate`, que es una columna
 * muerta que nadie escribe. La curva de olvido de la tarjeta «Retención» (docs/07 §8.2) junta las dos
 * fuentes, y esta tabla solo pone los puntos diferidos.
 *
 * **Primera desviación de docs/03 §2.5:** [originBlockId], que el documento no tiene y que hoy no
 * resuelve ningún problema: es anticipación, y el KDoc del campo dice a qué se adelanta.
 *
 * **Segunda desviación:** el índice. El documento declara `Index("originSessionId")` y aquí va uno
 * **único** sobre `(originSessionId, delayBucket)`, que es lo que permite atar una respuesta diferida
 * a su sonda: `AnswerEntity` guarda `sessionId` y `delayBucket` y su `blockId` va nulo en las
 * diferidas justamente porque «van por `RetentionProbe`», así que ese par es la única forma de llegar
 * a la sonda desde la respuesta, y solo sirve si no hay dos filas con el mismo par. Una sesión tiene
 * como mucho una sonda por ventana: si el cierre de la sesión se repite —la app muere entre programar
 * y volver—, la segunda inserción falla en vez de duplicar un punto de la curva de olvido, como en
 * [AdaptiveUpdateEntity]. El índice empieza por `originSessionId`, así que sirve igual para buscar
 * las sondas de una sesión y el de docs/03 §2.5 sobraría: mismo criterio que allí.
 *
 * El **retraso efectivo** de docs/06 §7 —«se guarda siempre, no el nominal»— no lleva columna: se
 * **deriva** de [completedAt], [scheduledFor] y [delayBucket], que es el que nombra el nominal. La
 * fórmula, y la condición sin la cual esa derivación deja de ser exacta, están en el KDoc de
 * [scheduledFor], y son un contrato para quien programe la sonda: si no se cumple, lo que salga de
 * la resta no es el retraso que pide docs/06 §7. La derivación está **escrita una sola vez**, en
 * `RetentionWindows.effectiveDelay` (`:engine:metrics`), que es también quien pone el nominal al
 * programar la cita: nadie la repite con un `24.hours` propio.
 */
@Entity(
    tableName = "retention_probe",
    indices = [Index(value = ["originSessionId", "delayBucket"], unique = true)],
)
data class RetentionProbeEntity(
    @PrimaryKey val id: String,
    /** La sesión que se leyó. No es clave ajena, como el resto de tablas que apuntan a `session`. */
    val originSessionId: String,
    /**
     * El bloque sobre el que pregunta la sonda; null cuando pregunta por la sesión entera.
     *
     * **No está en docs/03 §2.5, y hoy no resuelve ningún problema: es anticipación.** La sesión del
     * programa es **un solo bloque** en el modo 5 (docs/08 §8, estado de la fase 5), así que
     * [originSessionId] ya dice qué se leyó. La sesión de varios bloques de docs/07 §7.1 —la completa
     * de 27 minutos— se movió a la fase 6 al cerrar la fase 5, junto con la ventana de 10 minutos, que
     * era su fila 9; docs/07 §7, último párrafo, lo dice desde el otro lado: los bloques 4 y 5 piden
     * configuración y texto por bloque y llegan en la fase 6.
     *
     * La columna se adelanta a esa sesión, donde sí hará falta: los bloques 4 y 5 son el par
     * comparable dentro de la sesión (RSVP con ORP y sin él) y `AnswerEntity.blockId` va nulo en las
     * diferidas —«van por `RetentionProbe`», docs/03 §2.5—, de modo que sin este campo una respuesta
     * diferida no podría decir cuál de los dos bloques midió. Se añade ahora porque ahora es barata
     * —la tabla no existe todavía en ninguna base y no hay filas que rellenar— y después sería una
     * migración sobre sondas cuyo bloque ya no se puede reconstruir.
     *
     * Nulo es un valor legítimo y no un centinela: mientras la sonda cuelgue de la sesión entera es lo
     * normal, y en un texto propio leído de una sentada no hay más bloque que ese.
     */
    val originBlockId: String?,
    /**
     * Cuándo toca: **el instante en que terminó la lectura sobre la que pregunta, más el nominal de
     * [delayBucket]** (24 h o 7 días, docs/06 §7). Esta columna es lo único que guarda ese origen.
     *
     * **El retraso efectivo se deriva, no se guarda.** docs/06 §7 pide guardarlo siempre y no el
     * nominal —«una prueba de 24 h respondida a las 40 h se registra con su retraso real»—, y aquí se
     * cumple con una resta en vez de con una columna:
     *
     * ```
     * retrasoEfectivo = (completedAt − scheduledFor) + nominal(delayBucket)
     * ```
     *
     * es decir, lo que se tardó de más sobre la cita, sumado al nominal de la ventana. Una columna
     * sería guardar dos veces el mismo hecho y poder contradecirse.
     *
     * **Contrato de quien programe la sonda.** La derivación es exacta solo si se cumple, y no hay
     * nada más que la garantice:
     * 1. `scheduledFor = finDeLaLectura + nominal(delayBucket)`, con el nominal que pone
     *    `RetentionWindows.nominalOf` (`:engine:metrics`, fase 7) y **nadie más**. [DelayBucket] sigue
     *    sin llevar duración —es una etiqueta de plan, no un retraso—, así que hasta la fase 7 el plazo
     *    lo fijaba solo el nombre de la ventana y cada quien lo escribía a mano; desde que
     *    `RetentionWindows` existe, el nominal tiene un dueño y esa es la duración que hay que usar
     *    aquí. `nominalOf` devuelve null en las ventanas que no son una cita, así que las dos que llegan
     *    a esta tabla son exactamente las que tienen plazo.
     * 2. «Fin de la lectura» es el fin del bloque sobre el que pregunta (`session_block.endedAt`) o,
     *    cuando la sonda cuelga de la sesión entera, `session.endedAt`, que el lector escribe al salir
     *    de la pantalla de lectura y **antes** del cuestionario (`ApplyPendingOutcomes`). No vale
     *    `Instant.now()` del momento de programar: contra 24 h la diferencia es despreciable, pero el
     *    número deja de ser el retraso desde la lectura para serlo desde el cierre, y nada en la fila
     *    distingue un criterio del otro.
     * 3. La fila no se reescribe. `RetentionDao.insert` es `ABORT` y ningún método de ese DAO toca
     *    esta columna: reprogramar una sonda movería el origen de la resta sin dejar rastro.
     *
     * Si el contrato se incumple, el retraso derivado sale mal **en silencio**: desde esta tabla no
     * hay forma de detectarlo.
     */
    val scheduledFor: Instant,
    /**
     * Cuándo se respondió; null = sin responder. **No cuenta como fallo** (docs/06 §7): una sonda que
     * se salta no es un cero, y la app la pide una vez y no insiste.
     */
    val completedAt: Instant?,
    /** [DelayBucket.HOURS_24] o [DelayBucket.DAYS_7] en la fase 7; ver el KDoc de la clase. */
    val delayBucket: DelayBucket,
    /**
     * Comprensión **bruta** de la sonda, 0..1; null = sin medir. Es la escala de docs/04 §7.1,
     * ponderada por los pesos de tipo de docs/06 §6 y con la trampa fuera, igual que
     * `session.comprehension`.
     *
     * Null con [completedAt] puesto es un caso real y no una incoherencia: la sonda se respondió y no
     * salió nada que puntuar —`Comprehension.of` devuelve null cuando ningún ítem puntúa—, y eso es
     * «sin medir» y no un cero (docs/00 P1). El suelo de cuatro ítems que puntúen de docs/09 G51 no
     * actúa al puntuar sino al **escribir el conjunto**: `LocalHeuristicGenerator.MIN_SCORING_ITEMS`
     * se niega a generar uno más corto, y el corpus curado no pasa por esa puerta.
     *
     * **Sin identificador de fórmula al lado**, a diferencia de `session.scoreFormulaId`, que se
     * congela «para recalcular el histórico en vez de invalidarlo». No hace falta columna: la sonda
     * **hereda la de su sesión de origen**, recuperable por [originSessionId] → `session.scoreFormulaId`.
     * Conviene saber qué identifica ese campo, para no pedirle de más: no cómo se obtuvo esta cifra
     * bruta —eso lo fijan docs/04 §7.1 y los pesos de docs/06 §6, iguales en todas las sesiones—, sino
     * con qué fórmula se combina una comprensión con una velocidad para dar la efectiva (docs/04 §7.2:
     * `chance_corrected_v1` por defecto, `thresholded_v1` en Ajustes, docs/10 §122d).
     *
     * Dónde la herencia se queda corta: una sesión **sin comprensión medida** guarda `"NONE"`
     * (`ScoreFormula.NONE`), que no es una fórmula sino su ausencia, así que de una sonda medida sobre
     * una sesión que no midió comprensión no se hereda ninguna.
     */
    val score: Double?,
    /**
     * **Procedencia y no tarea: el conjunto que gastó la prueba inmediata de esa lectura**, el que la
     * sonda no debe volver a preguntar. Lo escribe `ScheduleRetention` desde
     * `ClosedReading.questionSetId`, documentado allí con esas palabras.
     *
     * **Qué sirve la sonda, entonces:** el suyo, resuelto **al abrirse** con
     * `PrepareQuestions(..., Purpose.RETENTION, bucket)`, que pide una variante paralela por ventana
     * (`QuestionResolver.forRetention`, con su sal y su marca por ventana). Decidido así en la fase 7,
     * después de que esta columna se documentara como «el conjunto que hay que hacer»: servir lo que
     * pone aquí preguntaría a las 24 h lo mismo que el lector acababa de responder, y eso mide memoria
     * del cuestionario, que es exactamente lo que docs/10 §97b prohíbe («variante paralela nunca
     * usada»). La columna se queda —dice de qué medida viene la sonda y qué ítems **no** repetir, y
     * reconstruye el par inmediata/diferida sobre la misma lectura—, pero **nadie la sirve**.
     *
     * Por qué no se guarda aquí el conjunto de la sonda: no existe cuando se programa la cita. Se
     * resuelve al abrirla, con lo que haya entonces —el generador puede fallar, y entonces la sonda
     * dice «sin medir» en vez de preguntar lo de antes—, y lo que preguntó de verdad queda en las
     * respuestas, atadas a la sonda por `(originSessionId, delayBucket)` (ver el KDoc de la clase).
     *
     * **Sobre qué textos hay sonda.** En la fase 7 la variante C del corpus **no existe** —los doce
     * textos traen A y B—, así que sobre texto curado no se programa sonda diferida y la pantalla dice
     * «sin medir»; sobre texto propio se programa con preguntas generadas, que valen para entrenar y
     * no para una medida comparable (CLAUDE.md, regla 8). docs/06 §2.4 dejaba las dos salidas abiertas
     * —«se mide con preguntas generadas o no se mide, y la pantalla lo dice»—; elegir «sin medir» para
     * el texto curado es la decisión de la fase (docs/08 §8, fase 7).
     *
     * Cuando la C se escriba, sus **seis ítems van enteros** a la ventana de 24 h, y no partidos en
     * dos mitades de tres como propone la tabla de docs/06 §7 (docs/08 §8, decisión 2 de la fase): con
     * la ventana de 10 minutos fuera de esta fase no hay con quién repartirlos, y tres ítems quedan
     * por debajo del suelo de cuatro que puntúen de docs/09 G51, donde «la medida es el ruido». Es una
     * decisión y no una guarda: ese suelo lo aplica el generador local al escribir el conjunto, y un
     * conjunto curado de tres ítems no lo encontraría por el camino.
     */
    val questionSetId: String,
    /** Cuándo avisó la notificación de `WorkManager` (docs/06 §7); null mientras no se haya avisado. */
    val notifiedAt: Instant?,
)
