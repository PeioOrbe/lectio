package app.lectio.domain

import app.lectio.core.model.AnswerRecord
import app.lectio.core.model.QuestionRecord
import app.lectio.core.model.RetentionProbeRecord
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.SessionRecord
import app.lectio.core.model.SessionStepRecord
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.corpus.CorpusReservation
import app.lectio.engine.metrics.Comprehension
import app.lectio.engine.metrics.RetentionTiming
import app.lectio.engine.metrics.RetentionWindows
import app.lectio.qgen.api.Purpose
import app.lectio.qgen.api.QuestionSpec
import java.time.Clock
import java.time.Instant

/*
 * Abrir y cerrar una **sonda de retención diferida** (docs/06 §7, docs/03 §2.5): cargar la fila y el
 * trozo por el que pregunta, resolver **su** conjunto por su ventana, y al terminar puntuar y cerrarla
 * con `markCompleted`.
 *
 * Es la otra mitad de `ScheduleRetention`, que pone la cita, y el cliente de
 * `QuestionResolver.forRetention`, que decide qué se puede preguntar a las 24 h y a los 7 días. Lo que
 * aquí **no** hay:
 * nada de WorkManager —la cola es un puerto (`RetentionScheduler`) y el trabajador es de
 * `:data:sessions`—, ningún aviso, y ninguna pantalla.
 */

/**
 * Por qué una sonda **no se puede abrir**: falta una fila de las que necesita, o la fila que hay no se
 * sostiene. **No es «sin medir»** ([ProbeUnmeasuredReason]), y por eso son dos enumeraciones: «sin
 * medir» dice algo del material —el texto es del corpus y la variante C no existe— y esto dice que a
 * la app le falta un dato que ella misma escribió. Mezclarlos haría que un fallo de datos se
 * presentara como una propiedad de la medida (docs/00 P1).
 *
 * Ninguno de estos casos escribe nada: una sonda que no se puede abrir se queda **pendiente**, con su
 * `completedAt` nulo, que es lo que dice que nadie la ha respondido (docs/06 §7).
 */
enum class ProbeUnusableReason {
    /** No hay fila con ese identificador: la cola trae una sonda que la base ya no tiene. */
    NO_PROBE,

    /** La sonda nombra una sesión (`originSessionId`) que no está. */
    NO_SESSION,

    /**
     * No se sabe **qué lectura** midió, y sin eso no se puede escribir su respuesta.
     *
     * Dos causas, las dos de datos: el `originBlockId` no casa con ningún fragmento de la sesión, o la
     * sonda cuelga de la sesión entera (`originBlockId` nulo) y la sesión **tiene plan**, donde la
     * sesión entera no es ninguna lectura en concreto —el paso 0 de una sesión con plan es el
     * calentamiento (docs/07 §7.1)—.
     *
     * Es el caso que obliga a fallar **al abrir** y no al cerrar: `AnswerRecord.stepIndex` vale 0 por
     * defecto, así que seguir adelante escribiría la respuesta colgada del calentamiento y la
     * atribuiría a una lectura que no existe. Antes que escribir eso, no escribir.
     */
    NO_READING_STEP,

    /** La lectura no dice qué trozo leyó, o el trozo ya no está: sin trozo no hay de qué preguntar. */
    NO_SEGMENT,

    /** El trozo apunta a un texto cuya fila no está (borrado del todo, no quitado de la biblioteca). */
    NO_TEXT,

    /**
     * La fila lleva una ventana que no es una cita ([RetentionWindows.nominalOf] devuelve null): la
     * inmediata o la de diez minutos. Ninguna de las dos debería estar en `retention_probe` —la
     * inmediata vive en `answer` y la de diez minutos es un paso de la sesión (fase 6)—, y con ella no
     * se puede derivar ningún retraso, porque no hay nominal que deshacer.
     */
    NOT_A_DEFERRED_WINDOW,
}

/**
 * Por qué una sonda que **sí** se puede abrir no tiene nada que preguntar. Es «sin medir» con su
 * motivo (docs/00 P1), y cada uno se dice distinto porque cada uno se arregla distinto; son los mismos
 * tres que distingue la pantalla de comprensión (`UnmeasuredReason`), sin los que no puede darse en una
 * sonda.
 */
enum class ProbeUnmeasuredReason {
    /**
     * El texto es del corpus curado: a la ventana diferida le tocaría la **variante C**, y la C no
     * está escrita (docs/06 §7 y §2.4). Los doce textos del MVP traen la A y la B, y la prueba
     * inmediata de la sesión ya las gastó.
     *
     * **Es un motivo propio y no «no quedan variantes sin usar»** (G229): allí las variantes existían
     * y se agotaron; aquí nunca se escribieron. Y no es [NO_QUESTIONS]: no es que ningún generador
     * pudiera, es que servir la A o la B mediría memoria de la prueba y quemaría una variante que una
     * medida comparable necesita virgen (docs/10 §97b).
     *
     * `ScheduleRetention` ya se niega a programar una sonda sobre texto curado
     * ([RetentionPlan.CuratedWithoutVariant]), así que esto solo aparece en una sonda que ya estaba
     * puesta cuando el texto pasó a ser del corpus, o si algún día se programa igual. Se dice aquí
     * también porque quien abre la sonda no puede saber por qué se programó.
     *
     * Se decide por `text.isCurated`, que es la fila del texto, mientras la puerta del resolutor es
     * «este trozo tiene conjunto curado» (`CuratedSource.find`). En el corpus del MVP las dos
     * coinciden —un texto curado viaja con su trozo y sus conjuntos—; si divergieran, un texto curado
     * con un trozo sin conjuntos cuyo generador además fallara se diría con este motivo en vez de con
     * [NO_QUESTIONS].
     */
    NO_PARALLEL_VARIANT,

    /**
     * El texto está reservado para la línea base o para una transferencia (docs/06 §2.2), y una sonda
     * **gastaría** sus preguntas igual que entrenar: `PrepareQuestions` se niega antes de llamar al
     * resolutor, y ese reparto es exhaustivo a propósito.
     */
    RESERVED_TEXT,

    /** Ningún generador dio preguntas para este trozo, o ninguna pasó la puerta de calidad (docs/06 §3.3). */
    NO_QUESTIONS,
}

/**
 * Lo que sale de abrir una sonda, en los cuatro casos en que puede salir, **cada uno distinguible por
 * el tipo**.
 *
 * Es un sellado y no una pareja «preguntas o null» porque los tres «no» se dicen distinto y solo uno de
 * ellos significa que el lector ya hizo la prueba: con un nulo suelto, una sonda ya respondida y una
 * sobre texto curado caerían en el mismo sitio, y la pantalla diría «sin medir» de algo que sí se
 * midió, o al contrario (docs/00 P1).
 */
sealed interface RetentionProbeQuestions {
    /**
     * Lista para responder: la sonda, la lectura por la que pregunta, su trozo y las preguntas
     * **resueltas de nuevo**.
     *
     * «De nuevo» es la parte que importa: las preguntas **no** salen de `probe.questionSetId`, que es
     * el conjunto que gastó la prueba **inmediata** —procedencia y no tarea, docs/10 §97b—, sino de
     * `PrepareQuestions(…, Purpose.RETENTION, bucket)`, que pide una variante paralela por ventana. Se
     * resuelven al abrirse y no al programar la cita porque al programar no existen: el generador
     * puede fallar, y entonces la sonda dice «sin medir» en vez de repetir lo de antes.
     */
    data class Ready(
        val probe: RetentionProbeRecord,
        /** El paso de lectura que midió, del que cuelgan las respuestas (`answer.stepIndex`). */
        val reading: SessionStepRecord,
        /**
         * El trozo que se leyó. Los `sourceChar*` de cada ítem son offsets **del cuerpo del trozo** y
         * no del documento, que solo coinciden en el primero (`QuestionRecord.sourceCharStart`): quien
         * enseñe la evidencia tiene que cortar sobre `texto.substring(charStart, charEnd)`.
         */
        val segment: TextSegmentRecord,
        /**
         * El conjunto de la sonda, ya guardado. Dice de dónde salieron los ítems —generador, versión
         * con la marca de la ventana y calidad—, que es lo que separa esta fila de la del conjunto que
         * gastó la prueba inmediata del mismo trozo.
         */
        val stored: StoredQuestionSet,
        /**
         * Lo que se pregunta, en orden y **sin la trampa**: la trampa va con las inmediatas (docs/06
         * §7), y en una sonda su único efecto sería `Comprehension.trapFailed`, que `retention_probe`
         * no guarda en ninguna columna. Una sonda se pide una vez y no insiste, así que no se alarga
         * con un ítem cuyo resultado no se puede leer después.
         */
        val questions: List<QuestionRecord>,
        /**
         * Qué ventana sería esta respuesta **si se contestara ahora mismo**: el retraso efectivo desde
         * el fin de la lectura y si ha pasado la gracia del 25 % (`RetentionWindows.classify`).
         *
         * **Es provisional y el nombre lo dice.** El definitivo se calcula al cerrar, con el instante
         * que se escribe en `completedAt`: entre abrir y responder pasan minutos, y una sonda abierta
         * justo en el límite de la gracia se cierra fuera de ella. Quien lo enseñe tiene que decir «vas
         * por», no «midió».
         */
        val timingIfAnsweredNow: RetentionTiming,
    ) : RetentionProbeQuestions

    /**
     * Ya estaba respondida (`completedAt` puesto): **no se vuelve a abrir ni se reescribe nada**.
     *
     * La respuesta de una sonda no se pisa con otra, porque la segunda no mediría el olvido sino la
     * prueba anterior; es el mismo motivo por el que `markCompleted` solo escribe si el campo seguía
     * nulo. Lo que salió va en [point] y no en un `Double?`: una sonda respondida **sin nada que
     * puntuar** existe (G233, G303) y es «sin medir», no un cero, así que el `when` de quien lo pinte
     * tiene que escribir esa rama para compilar.
     */
    data class Answered(
        val probe: RetentionProbeRecord,
        val point: RetentionCurvePoint,
    ) : RetentionProbeQuestions

    /** No hay nada que servir, con su motivo. La sonda se queda pendiente: no se cierra sola. */
    data class Unmeasured(
        val probe: RetentionProbeRecord,
        val reason: ProbeUnmeasuredReason,
    ) : RetentionProbeQuestions

    /**
     * No se puede abrir porque falta una fila. [probe] es null solo cuando lo que falta es la sonda
     * misma, y entonces [probeId] es todo lo que se sabe de ella.
     */
    data class Unusable(
        val probeId: String,
        val probe: RetentionProbeRecord?,
        val reason: ProbeUnusableReason,
    ) : RetentionProbeQuestions
}

/**
 * Abre una sonda de retención diferida: carga la fila, encuentra la lectura por la que pregunta y
 * resuelve **su** conjunto por su `DelayBucket` (docs/06 §7, `docs/08` §8, grupo 2 de la fase 7).
 *
 * **Qué preguntas sirve.** Las que devuelve `PrepareQuestions` con [Purpose.RETENTION] y la ventana de
 * la sonda, que por debajo es `QuestionResolver.forRetention`: texto del corpus → nada (la variante C
 * no existe); texto propio → preguntas generadas con la semilla **salada por la ventana** y un
 * identificador de conjunto marcado con ella, para que la sonda de 24 h, la de 7 días y la prueba
 * inmediata no sean la misma fila. **Nunca** sirve `probe.questionSetId`: esa columna es procedencia
 * —el conjunto que gastó la inmediata, el que **no** hay que repetir— y servirla preguntaría lo que el
 * lector acababa de responder, que es medir memoria del cuestionario (docs/10 §97b).
 *
 * **Con qué se pide.** Con la configuración **congelada en esa lectura** y no con los ajustes de hoy
 * (regla 6, docs/10 §81d): las opciones por ítem (`optionCount`) y los ítems por bloque salen de
 * `reading.config`, y la semilla del hash del trozo, igual que en `StepQuestions` y en el cuestionario
 * libre —el mismo trozo da las mismas preguntas—. Si no fuera así, la sonda y su prueba inmediata
 * quedarían en escalas distintas y su diferencia dejaría de significar olvido. El suelo de cuatro ítems
 * que puntúen (G51) **no se aplica aquí**: actúa al escribir el conjunto —el generador local se niega a
 * hacerlo más corto— y nada de esto lo baja.
 *
 * **Qué escribe.** Solo lo que escribe `PrepareQuestions`: el conjunto resuelto queda guardado, de
 * forma idempotente y por un identificador derivado de lo que lo define, así que abrir la misma sonda
 * dos veces sirve exactamente las mismas preguntas. **No** toca `retention_probe` —ni `completedAt` ni
 * `notifiedAt`, que es del trabajador—, ni la sesión, ni ningún paso.
 */
class OpenRetentionProbe(
    private val probes: RetentionRepository,
    private val sessions: SessionRepository,
    private val texts: TextRepository,
    private val prepare: PrepareQuestions,
    private val clock: Clock,
) {
    suspend operator fun invoke(probeId: String): RetentionProbeQuestions {
        val probe = probes.get(probeId)
            ?: return RetentionProbeQuestions.Unusable(probeId, null, ProbeUnusableReason.NO_PROBE)
        return when {
            // Lo primero, antes de gastar una consulta: una respondida no se reabre (docs/06 §7).
            probe.completedAt != null ->
                RetentionProbeQuestions.Answered(probe, RetentionCurvePoint.of(probe))

            // Sin nominal no hay retraso que derivar: la ventana no es una cita y la fila no se sostiene.
            RetentionWindows.nominalOf(probe.delayBucket) == null ->
                unusable(probe, ProbeUnusableReason.NOT_A_DEFERRED_WINDOW)

            else -> serve(probe)
        }
    }

    /**
     * Las cuatro filas que necesita una sonda, leídas de una vez y repartidas después: con `return`
     * tempranos, «falta la sesión» y «falta el trozo» acabarían dando el mismo motivo en cuanto
     * alguien añadiera un paso en medio.
     */
    private suspend fun serve(probe: RetentionProbeRecord): RetentionProbeQuestions {
        val session = sessions.get(probe.originSessionId)
        val reading = session?.let { readingOf(probe, it) }
        val segment = reading?.segmentId?.let { texts.segment(it) }
        val text = segment?.let { texts.get(it.textId) }
        return when {
            session == null -> unusable(probe, ProbeUnusableReason.NO_SESSION)
            reading == null -> unusable(probe, ProbeUnusableReason.NO_READING_STEP)
            segment == null -> unusable(probe, ProbeUnusableReason.NO_SEGMENT)
            text == null -> unusable(probe, ProbeUnusableReason.NO_TEXT)
            else -> resolve(probe, reading, segment, text)
        }
    }

    /**
     * La lectura por la que pregunta la sonda, o null si no se puede determinar
     * ([ProbeUnusableReason.NO_READING_STEP]).
     *
     * Sale del **fragmento** que la sonda nombra (`originBlockId` → `session_block.stepIndex`), que es
     * justo para lo que existe esa columna: `answer.blockId` va nulo en las diferidas, así que sin ella
     * una respuesta diferida de una sesión de varios pasos no podría decir cuál midió.
     *
     * Sin fragmento solo hay una respuesta posible, y solo en una sesión **de un texto**: su paso 0,
     * que es el espejo de la sesión (docs/03 §2.4). En una sesión **con plan** la sesión entera no es
     * ninguna lectura —el paso 0 es el calentamiento—, así que se devuelve null y no se adivina: el
     * valor por defecto de `AnswerRecord.stepIndex` es 0 y escribirlo colgaría la respuesta del
     * calentamiento.
     *
     * No lee el `segmentId` de la sesión: lo que se leyó lo dicen los pasos, no la fila (v7).
     */
    private suspend fun readingOf(
        probe: RetentionProbeRecord,
        session: SessionRecord,
    ): SessionStepRecord? {
        val ofBlock = probe.originBlockId?.let { id ->
            sessions.blocksOf(session.id).firstOrNull { it.id == id }?.stepIndex
        }
        val index = ofBlock
            ?: SessionStepRecord.MIRROR_STEP.takeIf { session.planKind == SessionPlanKind.READING }
        return index?.let { sessions.step(session.id, it) }
    }

    /** El conjunto de la sonda, o «sin medir» con su motivo. */
    private suspend fun resolve(
        probe: RetentionProbeRecord,
        reading: SessionStepRecord,
        segment: TextSegmentRecord,
        text: TextRecord,
    ): RetentionProbeQuestions {
        val set = prepare(
            text = texts.content(segment.textId),
            segment = segment,
            spec = specOf(reading, segment),
            purpose = Purpose.RETENTION,
            bucket = probe.delayBucket,
        )
        // Sin la trampa: ver el KDoc de `Ready.questions`. Y `scoring` puede quedar vacío aunque el
        // conjunto exista, si lo único que trae es la trampa: eso no mide nada y es «sin medir».
        val asked = set?.scoring?.sortedBy { it.orderIndex }.orEmpty()
        return if (set == null || asked.isEmpty()) {
            RetentionProbeQuestions.Unmeasured(probe, reasonOf(text))
        } else {
            RetentionProbeQuestions.Ready(
                probe = probe,
                reading = reading,
                segment = segment,
                stored = set,
                questions = asked,
                timingIfAnsweredNow = RetentionWindows.classify(
                    scheduledFor = probe.scheduledFor,
                    completedAt = clock.instant(),
                    bucket = probe.delayBucket,
                ),
            )
        }
    }

    /**
     * Lo que se le pide al generador, **con lo congelado en la lectura que se mide** (regla 6):
     *
     * - `count`: los ítems por bloque de esa lectura, o los de siempre si la fila no los guarda (-1,
     *   las anteriores a la v4). Una sonda no reparte con nadie —la ventana de diez minutos, que sí
     *   reparte, no pasa por `retention_probe`—, así que pide lo mismo que pidió su inmediata.
     * - `optionCount`: la *k* de la corrección por azar con la que se midió aquella lectura. La *k* con
     *   la que se **puntúa** sale después de cada pregunta guardada (`AnswerScoring.optionCountOf`), no
     *   de aquí: si un ítem tuviera tres opciones, su azar sigue siendo el suyo (docs/03 §2.5).
     * - `seed`: el hash del trozo, la misma que usan `StepQuestions` y el cuestionario libre. El
     *   resolutor la **sala con la ventana** antes de generar, que es lo que hace paralelas a las dos
     *   sondas del mismo trozo (docs/06 §7).
     */
    private fun specOf(
        reading: SessionStepRecord,
        segment: TextSegmentRecord,
    ) = QuestionSpec(
        count = reading.config.questionsPerBlock.takeIf { it > 0 } ?: QuestionSpec.DEFAULT_COUNT,
        optionCount = reading.config.optionCount.takeIf { it >= 2 } ?: QuestionSpec.DEFAULT_OPTIONS,
        seed = segment.contentHash.hashCode().toLong(),
    )

    /**
     * Sin preguntas, por qué. El orden es el de las puertas que se cruzaron: la reserva para a la
     * petición antes de llegar al resolutor (`PrepareQuestions`), y la variante que falta va antes que
     * «no se pudo generar nada», porque no es lo mismo no haberla escrito que no haber podido.
     */
    private fun reasonOf(text: TextRecord): ProbeUnmeasuredReason = when {
        text.reservedFor in RESERVED -> ProbeUnmeasuredReason.RESERVED_TEXT
        text.isCurated -> ProbeUnmeasuredReason.NO_PARALLEL_VARIANT
        else -> ProbeUnmeasuredReason.NO_QUESTIONS
    }

    private fun unusable(
        probe: RetentionProbeRecord,
        reason: ProbeUnusableReason,
    ) = RetentionProbeQuestions.Unusable(probe.id, probe, reason)

    private companion object {
        /** Las reservas de docs/06 §2.2, por su nombre guardado en `text.reservedFor`. */
        val RESERVED = setOf(CorpusReservation.BASELINE.name, CorpusReservation.TRANSFER.name)
    }
}

/**
 * Lo que queda de **responder** una sonda, en los tres casos en que puede quedar.
 *
 * [Recorded] se parte en dos porque una sonda respondida **sin nada que puntuar** es un caso real
 * (G233, G303) y es «sin medir», no un cero: si el tipo llevara un `Double?`, un `mapNotNull` o un
 * `?: 0.0` lo convertiría en una medida sin que nada avisara (docs/00 P1). Así, quien lo pinte tiene
 * que escribir la rama de [Recorded.Unscored], y en ella no hay número que pintar.
 */
sealed interface RetentionProbeAnswer {
    /**
     * Se cerró **en esta llamada**: la fila quedó con su `completedAt` y las respuestas guardadas.
     *
     * [probe] es la fila como quedó, no como estaba, para que quien la enseñe no tenga que volver a
     * leerla ni recomponerla a mano.
     */
    sealed interface Recorded : RetentionProbeAnswer {
        val probe: RetentionProbeRecord

        /**
         * La ventana de esta respuesta y su retraso efectivo, derivados del **mismo instante** que se
         * escribió en `completedAt` (`RetentionWindows.classify`). Fuera de la gracia del 25 % la
         * respuesta **se acepta igual y se agrupa aparte**; nunca se descarta (docs/10 §95b).
         */
        val timing: RetentionTiming

        /** Una por pregunta servida, con el `stepIndex` de la lectura y el `delayBucket` de la sonda. */
        val answers: List<AnswerRecord>

        /** Midió: la bruta de [comprehension] es lo que quedó en `retention_probe.score`. */
        data class Measured(
            override val probe: RetentionProbeRecord,
            override val timing: RetentionTiming,
            override val answers: List<AnswerRecord>,
            val comprehension: Comprehension,
        ) : Recorded {
            /**
             * Si el resultado es una medida por sí solo o se enseña como recuento («2 de 3»), por el
             * suelo de cuatro ítems que puntúan de G51. Es el mismo criterio que `StepScore`.
             */
            val measuresAlone: Boolean get() = StepQuestionSplit.measuresAlone(comprehension.scoredItems)
        }

        /**
         * Se respondió y **no había nada que puntuar**, así que se cerró sin puntuación: «sin medir» y
         * no un cero (docs/00 P1). La sonda **sí** se respondió —`completedAt` está puesto y el lector
         * hizo la prueba—, y lo que no midió es la prueba, no él.
         */
        data class Unscored(
            override val probe: RetentionProbeRecord,
            override val timing: RetentionTiming,
            override val answers: List<AnswerRecord>,
        ) : Recorded
    }

    /**
     * No se escribió nada, y [why] es exactamente lo que dijo la apertura:
     * [RetentionProbeQuestions.Answered] si ya estaba respondida —la respuesta que hay es la de antes, y
     * lo que se acaba de contestar **no** es lo que hay en la base—,
     * [RetentionProbeQuestions.Unmeasured] si no había nada que servir, y
     * [RetentionProbeQuestions.Unusable] si faltaba una fila.
     *
     * Se reutiliza el sellado de la apertura en vez de repetir sus casos: son los mismos hechos, y
     * duplicarlos dejaría dos sitios donde decidir si «ya estaba respondida» se cuenta como respuesta.
     */
    data class NotAnswered(val why: RetentionProbeQuestions) : RetentionProbeAnswer
}

/**
 * Cierra una sonda: puntúa lo respondido con los pesos **congelados en la lectura que midió**, guarda
 * las respuestas con el `stepIndex` de esa lectura y el `delayBucket` de la sonda, y llama a
 * `markCompleted` con la comprensión **bruta** (docs/06 §7, docs/04 §7.1).
 *
 * **Abre por dentro** ([OpenRetentionProbe], el `openProbe` del constructor) en vez de recibir las
 * preguntas: así se puntúa
 * exactamente lo que se sirvió, sin que quien llama pueda pasar otro conjunto, y una pantalla que muera
 * a mitad no pierde nada —resolver es determinista y guardar el conjunto es idempotente, así que al
 * volver se sirven las mismas preguntas—.
 *
 * **Lo que no toca, y es el punto entero.** No escribe en la fila de la **sesión** ni en el paso de
 * lectura: es el precedente exacto de `ScoreStepQuestions`, donde la comprensión diferida se queda en
 * su sitio, `excludedFromAnalysis = true`, con `scoreFormulaId = "NONE"` y **sin velocidad efectiva**,
 * porque la observación es la lectura y no la prueba (docs/04 §6.6). Una sonda que escribiera en la
 * sesión taparía la medida del día de la lectura con la de siete días después, y el adaptativo, los
 * niveles y las medias leerían como «lo que se entendió al leer» lo que queda una semana más tarde. Una
 * sonda diferida no tiene paso propio —solo la ventana de diez minutos lo tiene (fase 6)—, así que su
 * resultado vive en `retention_probe.score` y en sus respuestas, y en ningún otro sitio.
 *
 * **Por qué no usa `ScoreAnswers`**, que es el caso de uso hermano del cuestionario libre: corrige y
 * guarda igual, pero construye sus `AnswerRecord` **sin `stepIndex` y sin `answeredAt`**, así que las
 * filas saldrían con el 0 por defecto —el calentamiento en una sesión con plan— y sin la hora de
 * responder, que es de donde sale el retraso real de docs/06 §7. Se comparte lo que sí se puede
 * compartir, que es la corrección (`AnswerScoring`, la misma que usa `ScoreStepQuestions` por esta
 * misma razón), y las filas se escriben aquí. Si algún día `ScoreAnswers` acepta esos dos datos, esto
 * se queda en una llamada.
 *
 * **Idempotente, por la fila y no por lo que traiga quien llama**: `markCompleted` solo escribe si
 * `completedAt` seguía nulo y dice cuál de las dos cosas pasó ([ProbeWriteOutcome]). Con
 * `ALREADY_DONE` esto devuelve [RetentionProbeAnswer.NotAnswered] con la respuesta que ya había, en vez
 * de enseñar como recién medido algo que no se guardó.
 *
 * **Las dos escrituras no son atómicas**, y el orden está elegido: primero `markCompleted`, que es la
 * condicional, y las respuestas **solo si prendió**. Ningún puerto cubre las dos —una sonda no tiene
 * transacción propia como `completeQuestionStep`—, y al revés un cierre que se cruzara con otro dejaría
 * dos juegos de respuestas de la misma sonda en `answer`, que cualquier recuento por ventana contaría
 * dos veces. Lo que cuesta este orden: si el proceso muere entre las dos, la sonda queda con su
 * puntuación y sin el detalle de sus ítems. Es visible y no falsea la medida; el juego de respuestas
 * duplicado sí la falsearía.
 */
class AnswerRetentionProbe(
    private val openProbe: OpenRetentionProbe,
    private val probes: RetentionRepository,
    private val questions: QuestionRepository,
    private val clock: Clock,
) {
    suspend operator fun invoke(
        probeId: String,
        selections: List<Selection>,
    ): RetentionProbeAnswer {
        val opened = openProbe(probeId)
        return if (opened is RetentionProbeQuestions.Ready) {
            score(opened, selections)
        } else {
            RetentionProbeAnswer.NotAnswered(opened)
        }
    }

    private suspend fun score(
        ready: RetentionProbeQuestions.Ready,
        selections: List<Selection>,
    ): RetentionProbeAnswer {
        val probe = ready.probe
        val given = selections.associateBy { it.questionId }
        // Una por pregunta servida: la que no llega cuenta como dejada en blanco, como en
        // `ScoreStepQuestions`. Si en vez de eso se puntuara solo lo que llega, el denominador
        // encogería y la sonda saldría mejor que su inmediata, que sí cuenta los blancos: su
        // diferencia dejaría de significar olvido. Una selección de una pregunta que no se sirvió se
        // ignora: se puntúa lo que se preguntó.
        val answered = ready.questions.map { question -> question to (given[question.id] ?: blank(question)) }
        val comprehension = AnswerScoring.comprehensionOf(
            answered,
            AnswerScoring.optionCountOf(ready.questions),
            // los pesos por tipo que congeló la lectura que se mide (docs/10 §81d), no los de hoy:
            // con otros, la sonda y su inmediata quedarían en escalas distintas
            ready.reading.config.questionTypeWeights,
        )
        val at = clock.instant()
        // La bruta, que es la escala de `retention_probe.score` y la misma que `session.comprehension`
        // (docs/04 §7.1). La corregida no tiene columna y se recalcula de las respuestas con la *k* de
        // cada ítem; el identificador de fórmula se hereda de la sesión de origen (KDoc de la entidad).
        if (probes.markCompleted(probe.id, at, comprehension?.raw) == ProbeWriteOutcome.ALREADY_DONE) {
            return raced(probe)
        }
        val answers = answered.map { (question, selection) -> answerOf(ready, question, selection, at) }
        questions.saveAnswers(answers)
        val closed = probe.copy(completedAt = at, score = comprehension?.raw)
        val timing = RetentionWindows.classify(closed.scheduledFor, at, closed.delayBucket)
        return if (comprehension == null) {
            RetentionProbeAnswer.Recorded.Unscored(closed, timing, answers)
        } else {
            RetentionProbeAnswer.Recorded.Measured(closed, timing, answers, comprehension)
        }
    }

    /**
     * La respuesta de una pregunta de la sonda. Los dos campos que no puede poner un valor por defecto:
     *
     * - `stepIndex`, el de la **lectura** por la que pregunta, nunca el 0 por defecto de
     *   `AnswerRecord`: en una sesión con plan el paso 0 es el calentamiento, y la fila diría que se
     *   preguntó por algo que no se leyó. De ahí que la apertura falle cuando no se puede determinar.
     * - `delayBucket`, el de la sonda: es lo único que distingue esta respuesta de la inmediata de la
     *   misma lectura, que lleva las dos cosas iguales menos esta (docs/03 §2.5).
     *
     * `blockId` es el fragmento que la sonda nombra, si lo nombra. En las diferidas iba siempre nulo
     * («van por `RetentionProbe`»), y ponerlo no cambia cómo se llega a la sonda desde la respuesta,
     * que sigue siendo el par `(originSessionId, delayBucket)`.
     */
    private fun answerOf(
        ready: RetentionProbeQuestions.Ready,
        question: QuestionRecord,
        selection: Selection,
        at: Instant,
    ) = AnswerRecord(
        sessionId = ready.probe.originSessionId,
        blockId = ready.probe.originBlockId,
        questionId = question.id,
        selectedIndex = selection.selectedIndex,
        isCorrect = AnswerScoring.isCorrect(question, selection),
        responseMillis = selection.responseMillis,
        confidence = selection.confidence,
        delayBucket = ready.probe.delayBucket,
        stepIndex = ready.reading.stepIndex,
        answeredAt = at,
    )

    /**
     * Otro cierre ganó la carrera: se devuelve **lo que hay guardado**, releído, y no lo que se acaba
     * de responder. Si al releer la fila no está o sigue sin responder —que no debería pasar, porque
     * `markCompleted` no cambió nada—, se dice que no se puede usar en vez de inventarse un estado.
     */
    private suspend fun raced(probe: RetentionProbeRecord): RetentionProbeAnswer {
        val stored = probes.get(probe.id)
        return RetentionProbeAnswer.NotAnswered(
            if (stored?.completedAt != null) {
                RetentionProbeQuestions.Answered(stored, RetentionCurvePoint.of(stored))
            } else {
                RetentionProbeQuestions.Unusable(probe.id, stored, ProbeUnusableReason.NO_PROBE)
            },
        )
    }

    /** Sin responder: cuenta como fallo en el porcentaje y se distingue en la fila (`selectedIndex` nulo). */
    private fun blank(question: QuestionRecord) = Selection(question.id, selectedIndex = null, responseMillis = 0L)
}
