package app.lectio.engine.strength

import app.lectio.core.model.DoubtKind
import app.lectio.core.model.DoubtOutcome
import app.lectio.core.model.DoubtRaisedBy
import app.lectio.core.model.LoadOrigin
import app.lectio.core.model.StrengthDoubtRecord
import app.lectio.core.model.StrengthDoubtValues
import app.lectio.core.model.StrengthSetRecord
import java.time.Instant

/**
 * La cuenta del criterio 1 de la fase 12 en una sesión (capa C2a): «ninguna carga mal leída entre las que el detector
 * dio por seguras». Solo se puede medir con lo que el usuario revisó: lo que no miró no dice nada.
 *
 * @property safe las series de barra que el detector dio por seguras ([LoadAudit]).
 * @property reviewed de ellas, las que el usuario revisó y tienen carga final.
 * @property wrong de las revisadas, aquellas cuya carga final no es la que afirmó el detector.
 * @property wrongSetIds sus `id`, en el orden de la sesión.
 */
data class LoadAuditResult(
    val safe: Int,
    val reviewed: Int,
    val wrong: Int,
    val wrongSetIds: List<String>,
) {
    /** Las revisadas que sí eran la que dio. */
    val right: Int
        get() = reviewed - wrong

    /** Las seguras que nadie revisó: de ellas no se sabe nada. */
    val unreviewed: Int
        get() = safe - reviewed
}

/**
 * Cuántas cargas «seguras» del detector estaban mal, en las series de barra ([LoadRuns.isBarSet]) de **una** sesión,
 * serie a serie (docs/08 §8, criterio 1; capa C2a). La calcula el registro de cada sesión ([SessionLog.loadAudit]); el
 * diccionario de la exportación escribe la misma cuenta sobre los CSV, para que la rehaga cualquiera.
 *
 * - **Lo que afirmó el detector** de una serie: si tiene alguna duda de la carga **del usuario** contestada
 *   (`CONFIRMED` o `CORRECTED`), lo `detected` de la primera por `answeredAt`, que es lo que la serie decía cuando el
 *   usuario la miró por primera vez —en una [LoadOrigin.CARRIED], la carga de su raíz—; null si no proponía nada o era
 *   «sin medir». Si no tiene ninguna, su `loadKg` cuando su origen es [LoadOrigin.DETECTED] o [LoadOrigin.CARRIED]; y
 *   si no, nada.
 * - **Segura**: sin ninguna duda de la carga **del detector** que no sea `MOOT` —una así dice que el detector no la
 *   dio por segura—, y con algo afirmado. Una arrastrada sin carga —la raíz por confirmar o sin medir— no afirma
 *   ninguna carga, y no cuenta: «Poner la carga» en ella no es un error del detector.
 * - **Revisada**: segura, con alguna duda de la carga del usuario `CONFIRMED` o `CORRECTED`, y con su `loadKg` final.
 *   Quien contesta «sin medir» al revisarla dice que no lo sabe, y eso no la revisa.
 * - **Mal**: revisada, y su `loadKg` de ahora no es, en gramos, lo que afirmó el detector. «Están bien» y después
 *   «Corregir» la misma serie la cuentan mal: la primera confirma, pero la carga final no es la afirmada.
 * - **Una que sigue arrastrada** ([LoadOrigin.CARRIED]) al final: lo que el detector afirmó de ella es «los discos de
 *   su raíz» ([LoadRuns.rootOf]), así que su carga se compara con la de la raíz, no con la que llevaba cuando el
 *   usuario la miró. Lo que le llega de corregir la raíz después no es un error suyo —si la raíz era segura y estaba
 *   mal, el error se cuenta en la raíz, una vez—, y la carga que una raíz contestada por el usuario le pasó no es una
 *   lectura del detector. Así la cuenta no depende del orden de los toques. Una que el usuario sacó del tramo
 *   corrigiéndola ya no es arrastrada, y se compara con lo que afirmaba cuando la miró.
 *
 * Una duda es de una serie por su `setId`, o por su `setStartMicros` si no lo tiene. Qué sesiones entran en el
 * criterio —las de la lectura por el grosor, sin el modo de prueba y con su umbral congelado— no es de aquí.
 */
object LoadAudit {
    fun of(
        sets: List<StrengthSetRecord>,
        doubts: List<StrengthDoubtRecord>,
    ): LoadAuditResult {
        val safe = sets.filter(LoadRuns::isBarSet).sortedBy { it.orderIndex }.mapNotNull { auditOf(it, sets, doubts) }
        val wrong = safe.filter { it.wrong }.map { it.setId }
        return LoadAuditResult(
            safe = safe.size,
            reviewed = safe.count { it.reviewed },
            wrong = wrong.size,
            wrongSetIds = wrong,
        )
    }

    /** Cómo sale [set], una de [sets], en la cuenta; null si no es segura. */
    private fun auditOf(
        set: StrengthSetRecord,
        sets: List<StrengthSetRecord>,
        doubts: List<StrengthDoubtRecord>,
    ): Audited? {
        val loadDoubts = doubts.filter { it.kind == DoubtKind.LOAD && it.isOf(set) }
        val byUser = loadDoubts.filter { it.raisedBy == DoubtRaisedBy.USER && it.outcome in ANSWERED }
        val claim = claimOf(set, byUser)
        val doubtedByDetector = loadDoubts.any {
            it.raisedBy == DoubtRaisedBy.DETECTOR && it.outcome != DoubtOutcome.MOOT
        }
        val finalKg = set.loadKg
        return if (doubtedByDetector || claim == null) {
            null
        } else {
            // En una que sigue arrastrada, lo que afirmó es «la de su raíz»: con esa se compara, sea cual sea el orden.
            val expected = LoadRuns.rootOf(set, sets)?.loadKg ?: claim
            Audited(
                setId = set.id,
                reviewed = byUser.isNotEmpty() && finalKg != null,
                wrong = byUser.isNotEmpty() && finalKg != null && !sameLoad(finalKg, expected),
            )
        }
    }

    /** Lo que afirmó el detector de [set], con sus dudas de la carga del usuario ya contestadas, [byUser]. */
    private fun claimOf(
        set: StrengthSetRecord,
        byUser: List<StrengthDoubtRecord>,
    ): Double? {
        val first = byUser.minWithOrNull(compareBy<StrengthDoubtRecord, Instant?>(nullsLast()) { it.answeredAt })
        return when {
            first != null -> first.detected?.let(StrengthDoubtValues::decodeLoad)
            set.loadOrigin == LoadOrigin.DETECTED || set.loadOrigin == LoadOrigin.CARRIED -> set.loadKg
            else -> null
        }
    }

    private val ANSWERED = setOf(DoubtOutcome.CONFIRMED, DoubtOutcome.CORRECTED)

    /** Una serie segura en la cuenta: si se revisó y si estaba mal. */
    private class Audited(
        val setId: String,
        val reviewed: Boolean,
        val wrong: Boolean,
    )
}

/**
 * Si la duda es de [set]: por su `setId`, o, si no lo tiene, por el inicio de su serie, que es con lo que se vuelve a
 * casar (G714).
 */
internal fun StrengthDoubtRecord.isOf(set: StrengthSetRecord): Boolean =
    if (setId != null) setId == set.id else setStartMicros == set.startMicros && sessionId == set.sessionId
