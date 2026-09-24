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
 * TODO(fase 7, v8): esta entidad todavía **no** cuelga de `LectioDatabase` y la tabla no existe en
 * ninguna base. El salto a la v8 —añadirla a `@Database`, escribir su `Migration` y su caso en
 * `MigrationTest`, y exportar `schemas/…/8.json`— va en otro commit. Mientras tanto Room no procesa
 * ni esta entidad ni `RetentionDao`, así que **nadie ha validado su SQL**: al registrarla, comprobar
 * que el esquema exportado coincide con lo que declara esta clase.
 *
 * De las cuatro ventanas de docs/06 §7 la fase 7 llena dos, [DelayBucket.HOURS_24] y
 * [DelayBucket.DAYS_7]. La de 10 minutos no se implementa: su bloque anfitrión —el 9 de docs/07
 * §7.1— se fue a la fase 6 con la sesión de varios bloques. Y la inmediata no pasa por aquí: se
 * responde al terminar el bloque, vive en `answer` con `delayBucket = IMMEDIATE` y se resume en
 * `session.retentionImmediate`; la curva de olvido de la tarjeta «Retención» (docs/07 §8.2) junta
 * las dos fuentes, y esta tabla solo pone los puntos diferidos.
 *
 * **Primera desviación de docs/03 §2.5:** [originBlockId], que el documento no tiene. Su motivo está
 * en el campo.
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
 * El **retraso efectivo** de docs/06 §7 —«una prueba de 24 h respondida a las 40 h se registra con su
 * retraso real»— no lleva columna porque es una resta de lo que ya está aquí: [completedAt] menos
 * [scheduledFor] es lo que se tardó de más sobre la cita, y sumándole el nominal de [delayBucket] sale
 * el retraso real desde la lectura. Quien agrupe la curva lo calcula; guardarlo sería guardar dos
 * veces el mismo hecho y poder contradecirse.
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
     * **No está en docs/03 §2.5** y hace falta, porque docs/07 §7.1 pone la retención *por bloque*:
     * «3 ítems sobre el bloque 4 o 5». Con la entidad del documento ese bloque no se recupera por
     * ningún lado —`AnswerEntity.blockId` va nulo en las diferidas, y la sonda solo guardaba la
     * sesión—, así que la respuesta de las 24 h no sabría decir qué se leyó. Los bloques 4 y 5 de la
     * sesión completa son el par comparable de la sesión (RSVP con ORP y sin él): perder cuál de los
     * dos midió la sonda deja la ventana diferida fuera de la única comparación que la sesión monta.
     *
     * Nulo es un valor legítimo y no un centinela: mientras la sesión de varios bloques no exista
     * —es de la fase 6— la sonda cuelga de la sesión entera, y en un texto propio leído de una sentada
     * no hay más bloque que ese.
     */
    val originBlockId: String?,
    /** Cuándo toca: fin de la lectura más el nominal de [delayBucket] (docs/06 §7). */
    val scheduledFor: Instant,
    /**
     * Cuándo se respondió; null = sin responder. **No cuenta como fallo** (docs/06 §7): una sonda que
     * se salta no es un cero, y la app la pide una vez y no insiste.
     */
    val completedAt: Instant?,
    /** [DelayBucket.HOURS_24] o [DelayBucket.DAYS_7] en la fase 7; ver el KDoc de la clase. */
    val delayBucket: DelayBucket,
    /**
     * Comprensión **bruta** de la sonda, 0..1; null = sin medir. Null con [completedAt] puesto es un
     * caso real y no una incoherencia: si los ítems que puntúan no llegan al suelo de cuatro (docs/09
     * G51) la sonda se respondió pero no midió nada, y decir «sin medir» es lo honesto (docs/00 P1).
     */
    val score: Double?,
    /**
     * El conjunto que hay que hacer. En la fase 7 la variante C del corpus **no existe** —los doce
     * textos traen A y B—, así que sobre texto curado no se programa sonda diferida y la pantalla dice
     * «sin medir» (docs/06 §2.4 y §7); sobre texto propio se programa con preguntas generadas, que
     * valen para entrenar y no para una medida comparable (CLAUDE.md, regla 8).
     *
     * Cuando la C se escriba, sus **seis ítems van enteros** a la ventana de 24 h, y no partidos en
     * dos mitades de tres como propone la tabla de docs/06 §7: con la ventana de 10 minutos fuera de
     * esta fase no hay con quién repartirlos, y tres ítems quedan por debajo del suelo de cuatro que
     * puntúen (docs/09 G51), es decir, una sonda que no mediría nada.
     */
    val questionSetId: String,
    /** Cuándo avisó la notificación de `WorkManager` (docs/06 §7); null mientras no se haya avisado. */
    val notifiedAt: Instant?,
)
