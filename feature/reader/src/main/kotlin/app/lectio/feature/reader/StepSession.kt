package app.lectio.feature.reader

import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.StepStatus
import app.lectio.domain.AbandonTrainingSession
import app.lectio.domain.BlockOutcome
import app.lectio.domain.BlockSpec
import app.lectio.domain.CompleteReadingStep
import app.lectio.domain.DeviceContext
import app.lectio.domain.PrepareStepReading
import app.lectio.domain.ReadingMaterial
import app.lectio.domain.RecordStepBlock
import app.lectio.domain.SessionLifecycle.Companion.canResume
import app.lectio.domain.SessionProgress
import app.lectio.domain.StepReading
import app.lectio.domain.noteStepDevice
import app.lectio.feature.reader.block.Presented

/**
 * La lectura de un **paso** de una sesión con plan (docs/07 §7.1 y docs/02 §4, docs/07 §7.1): el
 * lector se engancha a la sesión ya abierta —la abrió `StartTrainingSession`— y lee el texto, el trozo y
 * la configuración que el plan congeló para ese paso. No abre ni cierra la sesión, salvo para abandonarla.
 *
 * - **Qué se lee** ([prepare]). Lo que da `PrepareStepReading`: el material con el snapshot **del paso**,
 *   la palabra de partida y el WPM —el del plan, o al retomar el del último tramo **de este paso**—, si la
 *   velocidad va bloqueada y el papel. Un paso que ya no está pendiente, o de una sesión cerrada, no se lee
 *   y sigue con la sesión ([gone]): el anfitrión pregunta a la base qué paso toca (docs/02 §4), como hace el
 *   ejercicio. Antes se cierran las sesiones que llevan más de 30 minutos sin actividad (docs/10 §103), así
 *   que el paso de una sesión caducada —una pantalla restaurada encima del inicio— tampoco se lee. Uno que
 *   no existe o que no es de este lector (el modo 1 va por su pantalla) no se lee: el lector dice que el
 *   paso no está. Y uno cuyo texto no tiene cuerpo —restaurado desde la nube sin
 *   reimportar, docs/03 §5.1— lo dice así ([bodyMissing]), con la sesión abierta.
 * - **Abrir** ([open]). Nada que abrir: el progreso es el del paso repuesto con sus fragmentos
 *   ([StepReading.progress]), y la pasada empieza en su palabra. Retomar tras matar el proceso es esto
 *   mismo: los fragmentos de este paso y ningún otro. El dispositivo va a la fila de la sesión
 *   (`noteStepDevice`): si el ahorro de batería está activo ahora, la sesión queda marcada como si lo
 *   hubiera estado al empezar (G18) y los pasos que se cierren desde ahora quedan fuera del análisis; en
 *   la primera lectura de la sesión, la fila toma además el refresco de la pantalla que presenta.
 * - **Los avisos previos** ([warnsAtStart]) salen una vez por sesión, en su primera lectura, y además en
 *   el paso en que el ahorro de batería marca la sesión: docs/10 §106d pide aviso **y** marca, y encendido
 *   a mitad de la sesión deja fuera del análisis los pasos que quedan.
 * - **Cada fragmento** va a `RecordStepBlock` con su `stepIndex`, también en el punto de guardado (G17).
 * - **Al terminar el texto** ([finish]) se cierra el paso con `CompleteReadingStep` —completo solo si se
 *   vio todo, también tras retomarlo (`SessionProgress.sawEverything`, G18)— y la sesión sigue abierta: el
 *   lector dice «paso hecho» a la navegación, que vuelve al anfitrión de la sesión. Ni resumen, ni trozo
 *   siguiente, ni cuestionario: son otros pasos.
 * - **Nada congelado cambia** ([locks]; decidido al abrir la fase 6): ni el panel ni los atajos ofrecen
 *   lo que congela el snapshot, y volver de Ajustes no reabre nada (no hay G12). En los dos pasos del par
 *   tampoco la velocidad: es la condición de la comparación (docs/07 §7.1). Y en un bloque de un
 *   experimento ([experiment]) tampoco, por lo mismo un piso más arriba: la fijó el preregistro
 *   (docs/08 §3.1), y ahí además no se ve (docs/10 §179c).
 * - **Salir** ([abandon]) cierra la sesión entera como incompleta (`AbandonTrainingSession`), con lo ya
 *   hecho guardado. Si este paso llegó a leerse, se cierra antes, incompleto: lo leído queda como un paso
 *   hecho a medias y no como uno pendiente de una sesión cerrada.
 *
 * **El refresco** no cierra nada: la sesión con plan no se puede reabrir en otra, como una de un texto
 * (G18), y abandonar 27 minutos por eso sería desproporcionado. La fila lo toma de la primera lectura; cada
 * fragmento mide su timing con el periodo de fotograma de ahora, así que su validez es la de lo que se
 * presentó. Lo que no queda escrito es que un paso posterior se leyera con otro refresco que el de la fila.
 */
internal class StepSession(
    private val use: ReaderUseCases,
    val sessionId: String,
    val stepIndex: Int,
) : SessionBinding {
    override var guided = false
        private set

    override val programLevel: Int? get() = null

    /** Los dos pasos del par no dejan cambiar la velocidad. Vale después de [prepare]. */
    var speedLocked = false
        private set

    /**
     * Si la sesión de este paso es la de un experimento (`plannedBy = EXPERIMENT`). Vale después de
     * [prepare], y es lo único de lo que sale el corte de docs/10 §179c: el WPM no se pinta y no se
     * cambia mientras el bloque se mide. No hay ninguna otra señal —ni el tipo de plan ni el modo
     * distinguen una sesión de experimento de una de entrenamiento—, así que sale de la fila.
     */
    var experiment = false
        private set

    /**
     * Si es la primera lectura de la sesión que empieza: los avisos previos salen una vez por sesión, no
     * en cada paso. Se deduce de los pasos guardados —ninguna otra lectura de la sesión ha empezado—, que
     * sobreviven a la muerte del proceso; un paso retomado en su palabra no es el primero.
     */
    var firstReading = true
        private set

    /**
     * Si el paso ya no es para leer: existe y no está pendiente —lo cerró una pasada anterior, o el proceso
     * murió entre cerrarlo y volver al anfitrión—, o su sesión ya no está abierta. Vale después de [prepare],
     * y solo cuando no hay material. No es un error: el lector sigue con la sesión, que es lo que dice la
     * base (docs/02 §4), y no escribe nada.
     */
    var gone = false
        private set

    override var bodyMissing = false
        private set

    /** Si el ahorro de batería marcó la sesión al abrir este paso. Vale después de [open]. */
    private var markedNow = false

    private var reading: StepReading? = null
    private var progress: SessionProgress? = null

    override val warnsAtStart: Boolean get() = firstReading || markedNow

    // Tres salidas que dicen tres cosas distintas: no se pudo preparar (y por qué), el paso no se retoma en
    // este lector, o el material.
    @Suppress("ReturnCount")
    override suspend fun prepare(): ReadingMaterial? {
        bodyMissing = false
        gone = false
        // docs/10 §103: pasados 30 minutos sin actividad la sesión no se retoma por ningún camino. Una pantalla
        // restaurada encima del inicio no pasa por `resumable`, y una sesión con plan se cierra completa si
        // ningún paso quedó a medias (regla D1a): se mira antes de dejar hacer el paso, y una sesión que esto
        // cierra cae en [gone] como cualquier sesión cerrada
        tolerantly { use.lifecycle.closeExpired() }
        val prepared = tolerantly(onBodyMissing = { bodyMissing = true }) { use.steps.prepare(sessionId, stepIndex) }
        if (prepared == null) {
            gone = !bodyMissing && isGone()
            return null
        }
        val r = prepared.takeIf { it.step.mode.canResume } ?: return null
        reading = r
        guided = r.step.mode == ReadingMode.GUIDED_FIXATIONS
        speedLocked = r.speedLocked
        experiment = r.session.plannedBy == SessionOrigin.EXPERIMENT
        val othersRead = tolerantly { use.sessions.stepsOf(sessionId) }.orEmpty()
            .any { it.stepIndex != stepIndex && it.textId != null && it.startedAt != null }
        firstReading = !r.resuming && !othersRead
        return r.material
    }

    /**
     * Por qué no se pudo preparar, mirado en la base: la sesión existe y está cerrada, o el paso existe y no
     * está pendiente. Una sesión o un paso que no existen no cuentan: eso sí es un paso que no está.
     */
    @Suppress("ReturnCount") // cada salida temprana es una de las dos preguntas del KDoc, en su orden
    private suspend fun isGone(): Boolean {
        val session = tolerantly { use.sessions.get(sessionId) } ?: return false
        if (!session.isOpen) return true
        val step = tolerantly { use.sessions.step(sessionId, stepIndex) } ?: return false
        return step.status != StepStatus.PENDING
    }

    override suspend fun open(
        m: ReadingMaterial,
        compiled: Presented,
        device: DeviceContext,
        carried: Carried?,
    ): Opening {
        val r = checkNotNull(reading) { "el paso $stepIndex de $sessionId se abre después de prepararlo" }
        progress = r.progress(compiled.items)
        markedNow = tolerantly { use.sessions.noteStepDevice(sessionId, stepIndex, device) } == true
        return Opening(r.wpm, r.startWord)
    }

    /** El del paso: lo que el plan dice que se lee. `RecordStepBlock` guarda el fragmento con él. */
    override fun specOf(snapshot: SessionConfigSnapshot): BlockSpec {
        val step = checkNotNull(reading).step
        return BlockSpec(step.mode, step.kind)
    }

    override suspend fun save(outcome: BlockOutcome) {
        val p = progress ?: return
        use.steps.record(sessionId, stepIndex, p, outcome)
    }

    override suspend fun abandon() {
        val started = tolerantly { use.sessions.step(sessionId, stepIndex)?.startedAt != null } == true
        if (started) use.steps.complete(sessionId, stepIndex, completed = false)
        use.steps.abandon(sessionId)
    }

    override fun locks(intent: ReaderIntent): Boolean =
        StepLocks.lockedByPlan(intent) || ((speedLocked || experiment) && StepLocks.changesSpeed(intent))

    /**
     * El texto terminó: el paso se cierra, completo solo si se vio todo —un salto hacia delante deja
     * palabras sin ver y el paso fuera del análisis (G18), también si el paso se retomó tras matar el
     * proceso, cuyos fragmentos solo guardan sus extremos (`SessionProgress.sawEverything`)—, y la sesión
     * sigue abierta.
     */
    suspend fun finish() {
        val allSeen = progress?.sawEverything == true
        use.steps.complete(sessionId, stepIndex, completed = allSeen)
    }
}

/** Decisiones puras sobre lo que un paso no deja cambiar: las leen [StepSession] y el estado de la pantalla. */
internal object StepLocks {
    /**
     * Lo que un paso de una sesión con plan no deja cambiar: **todo lo que congela el snapshot** —ORP, guía
     * central, temporización, letra, tema, palabras por fijación, fijaciones por renglón y guía—, que en
     * una lectura de un texto cierra la sesión y abre otra en la misma palabra (G12). En una sesión con
     * plan nada congelado cambia a mitad (decidido al abrir la fase 6): cada paso se presenta con lo que
     * el plan le congeló, y lo que se cambie en Ajustes vale para la próxima sesión.
     */
    fun lockedByPlan(intent: ReaderIntent): Boolean = when (intent) {
        ReaderIntent.ToggleOrp,
        ReaderIntent.ToggleCenterGuide,
        ReaderIntent.CycleGuideLevel,
        is ReaderIntent.SetTimingMode,
        is ReaderIntent.SetFontSize,
        is ReaderIntent.SetTheme,
        is ReaderIntent.SetWordsPerFixation,
        is ReaderIntent.SetFixationsPerLine,
        is ReaderIntent.SetGuideLevel,
        -> true
        else -> false
    }

    /** Lo que cambia el WPM pedido: lo que el par de la sesión completa no deja tocar (docs/07 §7.1). */
    fun changesSpeed(intent: ReaderIntent): Boolean = intent == ReaderIntent.SpeedUp || intent == ReaderIntent.SpeedDown
}

/** Los casos de uso con los que el lector lee un paso de una sesión con plan, juntos. */
internal class StepUseCases(
    val prepare: PrepareStepReading,
    val record: RecordStepBlock,
    val complete: CompleteReadingStep,
    /** Salir de un paso cierra la sesión entera (docs/02 §4). */
    val abandon: AbandonTrainingSession,
)
