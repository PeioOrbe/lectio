package app.lectio.feature.strength

import app.lectio.core.model.BodyWeightRecord
import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthPreferences
import app.lectio.domain.strength.DiscChange
import app.lectio.domain.strength.DiscUpdate
import app.lectio.engine.strength.BodyWeights
import app.lectio.engine.strength.DiscColorCheck
import app.lectio.engine.strength.DiscColors
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/*
 * Los discos, sus colores y el peso corporal (fase 12, capa E, G768; contrato de la capa E §5; maqueta «Discos»): cada
 * disco con su color, su nombre y sus medidas, si su color se distingue de los otros, y su foto; la barra; la tarjeta
 * de referencia; y el peso corporal, con «Apuntar».
 *
 * **Lo que se dice de un color es una ayuda, no una garantía** (`DiscColors`): compara las fotos entre sí, y lo que
 * valdrá es lo que lea el detector. **Lo que no se ha medido es null y se dice** —«sin fotografiar», «diámetro sin
 * medir»—, nunca un número de relleno. Y **un peso o una medida fuera de lo posible no se acota**: no se guarda, y se
 * dice el rango (`RecordBodyWeight`, `UpdateDiscs`).
 */

/** Un disco del inventario, con lo que se puede decir de su color. */
data class DiscRow(
    val disc: DiscSpec,
    val check: DiscColorCheck,
)

/**
 * El peso corporal, como lo dice su tarjeta. **Su validez se dice con los dos instantes que la dan** (L2-10), no en
 * días de calendario: `BodyWeights.validFor` compara instantes —la sesión que empieza a `bodyWeightValidityDays` × 24 h
 * de la hora en que se apuntó, o menos, antes o después—, así que un peso apuntado el 12 a las 8:00 no vale para una
 * sesión del 19 a las 19:00 aunque sea «a 7 días de esa fecha». Las horas, ya en la zona del sistema (como en Fuerza).
 */
sealed interface BodyWeightView {
    data object Loading : BodyWeightView

    /** Ninguno apuntado: las dominadas no tienen carga. */
    data class None(val validityDays: Int) : BodyWeightView

    /**
     * El que vale para una sesión que empiece ahora (`BodyWeights.validFor`): cuándo se apuntó, y desde y hasta cuándo
     * vale para las sesiones que empiecen —los dos extremos dentro—.
     */
    data class Current(
        val kg: Double,
        val recordedAt: LocalDateTime,
        val validFrom: LocalDateTime,
        val validUntil: LocalDateTime,
    ) : BodyWeightView

    /** El último apuntado, que no vale para una sesión que empiece ahora: lo mismo, y queda fuera. */
    data class Stale(
        val kg: Double,
        val recordedAt: LocalDateTime,
        val validFrom: LocalDateTime,
        val validUntil: LocalDateTime,
    ) : BodyWeightView
}

/** Por qué no se apuntó un peso. */
sealed interface WeightProblem {
    /** Lo escrito no es un número de kilos: no se le ha preguntado a nadie. */
    data object NotANumber : WeightProblem

    /** Fuera de [allowedKg] (`RecordBodyWeight`): no se apuntó nada. */
    data class OutOfRange(val allowedKg: ClosedFloatingPointRange<Double>) : WeightProblem

    data object Failed : WeightProblem
}

/**
 * Un disco abierto para cambiar su nombre y sus medidas, en centímetros con un decimal como mucho: lo que se escribe,
 * tal cual, hasta «Guardar». Vacío es «sin medir».
 */
data class DiscEditor(
    val weightKg: Double,
    val name: String,
    val diameter: String,
    val thickness: String,
    val saving: Boolean = false,
    val problem: EditProblem? = null,
)

/** Por qué no se guardó un disco: nada de lo de la llamada se escribió (`UpdateDiscs`). */
sealed interface EditProblem {
    /** Una medida no se entiende como centímetros con un decimal como mucho. */
    data object NotCentimetres : EditProblem

    data class DiameterOutOfRange(val allowedMm: IntRange) : EditProblem

    data class ThicknessOutOfRange(val allowedMm: IntRange) : EditProblem

    data object NoSuchDisc : EditProblem

    data object Failed : EditProblem
}

/**
 * «Fotografiar» abierto: el encuadre de la frontal con su recuadro, para el disco de [weightKg].
 *
 * @property viewfinder lo que enseña su caja: el permiso, abriéndose, el encuadre o que no se abrió.
 * @property reading se está leyendo el color: «Leer el color» no se puede volver a tocar.
 */
data class PhotoPane(
    val weightKg: Double,
    val viewfinder: ViewfinderState,
    val reading: Boolean = false,
    val problem: PhotoProblem? = null,
)

/** Por qué no se guardó un color. */
enum class PhotoProblem {
    /** La cámara no dio imagen (`ColorSampler` dio null). */
    NO_IMAGE,

    NO_SUCH_DISC,

    FAILED,
}

/**
 * @property barKg la barra de los ajustes; null mientras se leen.
 * @property editing el disco abierto para cambiar su nombre y sus medidas; null sin ninguno.
 * @property photo «Fotografiar» abierto; null sin él.
 */
data class DiscsUiState(
    val discs: List<DiscRow> = emptyList(),
    val barKg: Double? = null,
    val bodyWeight: BodyWeightView = BodyWeightView.Loading,
    val weightInput: String = "",
    val savingWeight: Boolean = false,
    val weightProblem: WeightProblem? = null,
    val editing: DiscEditor? = null,
    val photo: PhotoPane? = null,
) {
    /** Lo que atrás deshace antes de salir —primero «Fotografiar», luego «Editar»—; null, nada abierto: atrás sale. */
    val undo: DiscsIntent?
        get() = when {
            photo != null -> DiscsIntent.CancelPhoto
            editing != null -> DiscsIntent.CancelEdit
            else -> null
        }
}

sealed interface DiscsIntent {
    data object Back : DiscsIntent

    /** «Editar» el disco de [weightKg]. */
    data class Edit(val weightKg: Double) : DiscsIntent

    data class EditName(val text: String) : DiscsIntent

    data class EditDiameter(val text: String) : DiscsIntent

    data class EditThickness(val text: String) : DiscsIntent

    data object SaveEdit : DiscsIntent

    data object CancelEdit : DiscsIntent

    /** «Fotografiar» o «Repetir foto» del disco de [weightKg]. */
    data class TakePhoto(val weightKg: Double) : DiscsIntent

    /** «Leer el color» del recuadro. */
    data object ReadColor : DiscsIntent

    data object CancelPhoto : DiscsIntent

    /** «Permitir la cámara»: lo resuelve la ruta, que tiene el lanzador del permiso. */
    data object AllowCamera : DiscsIntent

    /** «Abrir los ajustes de Lectio», cuando Android ya no pregunta: lo resuelve la ruta. */
    data object OpenAppSettings : DiscsIntent

    /** «Volver a probar» el encuadre. */
    data object RetryViewfinder : DiscsIntent

    data class WeightInput(val text: String) : DiscsIntent

    /** «Apuntar» el peso escrito. */
    data object RecordWeight : DiscsIntent
}

/** De los ajustes y los pesos apuntados a lo que pinta la pantalla. Funciones puras. */
internal object DiscsMapping {
    /** Cada disco con lo que se puede decir de su color (`DiscColors.check`), en el orden del inventario. */
    fun rows(discs: List<DiscSpec>): List<DiscRow> = discs.zip(DiscColors.check(discs), ::DiscRow)

    /**
     * El peso corporal en [now]: el que vale para una sesión que empiece ahora, con los días de [preferences]
     * —los que congelará la próxima sesión—; si no vale ninguno, el último apuntado; y si no hay, ninguno. De cada uno,
     * los dos instantes entre los que vale (L2-10): su hora menos y más esos días de 24 h, que es lo que compara
     * `BodyWeights.validFor`, pasados a [zone] cada uno por su cuenta —con un cambio de hora en medio, el extremo no
     * cae a la misma hora de reloj que el apunte, y es el extremo el que manda—.
     */
    fun bodyWeight(
        entries: List<BodyWeightRecord>,
        preferences: StrengthPreferences,
        now: Instant,
        zone: ZoneId,
    ): BodyWeightView {
        val days = preferences.bodyWeightValidityDays
        val validity = Duration.ofDays(days.toLong())
        val current = BodyWeights.validFor(now, entries, days)
        val latest = entries.maxByOrNull { it.recordedAt }
        fun local(at: Instant): LocalDateTime = LocalDateTime.ofInstant(at, zone)
        return when {
            current != null -> BodyWeightView.Current(
                kg = current.kg,
                recordedAt = local(current.recordedAt),
                validFrom = local(current.recordedAt.minus(validity)),
                validUntil = local(current.recordedAt.plus(validity)),
            )
            latest != null -> BodyWeightView.Stale(
                kg = latest.kg,
                recordedAt = local(latest.recordedAt),
                validFrom = local(latest.recordedAt.minus(validity)),
                validUntil = local(latest.recordedAt.plus(validity)),
            )
            else -> BodyWeightView.None(days)
        }
    }

    /**
     * Lo escrito en el editor como cambios del disco: el nombre, y cada medida en milímetros o null si está vacía.
     * null si alguna medida no se entiende.
     */
    fun changes(editor: DiscEditor): DiscEdit? {
        val diameter = measure(editor.diameter)
        val thickness = measure(editor.thickness)
        return if (diameter == null || thickness == null) {
            null
        } else {
            DiscEdit(
                name = DiscChange.ColorName(editor.name),
                diameter = DiscChange.Diameter(diameter.mm),
                thickness = DiscChange.Thickness(thickness.mm),
            )
        }
    }

    /**
     * Unos kilos escritos a mano: «72,5» o «72.5». null si no son un número. No se acota nada: eso lo dice el
     * dominio.
     */
    fun kilosOf(text: String): Double? = text.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }

    /** Lo que dijo `UpdateDiscs` del editor, como problema; null si se guardó. */
    fun problemOf(update: DiscUpdate): EditProblem? = when (update) {
        is DiscUpdate.Updated -> null
        DiscUpdate.NoSuchDisc -> EditProblem.NoSuchDisc
        is DiscUpdate.OutOfRange -> when (update.change) {
            is DiscChange.Thickness -> EditProblem.ThicknessOutOfRange(update.allowedMm)
            else -> EditProblem.DiameterOutOfRange(update.allowedMm)
        }
    }

    /** Una medida escrita: vacía es «sin medir» (mm null); si no se entiende, null. */
    private fun measure(text: String): Measure? =
        if (text.isBlank()) Measure(null) else millimetresOf(text)?.let { Measure(it) }

    /**
     * Unos centímetros escritos a mano, en milímetros: «45», «3,5» o «3.5», con un decimal como mucho, que es lo que
     * cabe en un milímetro. null si no se entiende; un texto vacío no llega aquí, que es «sin medir».
     */
    private fun millimetresOf(centimetres: String): Int? = CENTIMETRES
        .matchEntire(centimetres.trim())
        ?.let { match ->
            val whole = match.groupValues[1].toInt()
            val tenth = match.groupValues[2].ifEmpty { "0" }.toInt()
            whole * MM_PER_CM + tenth
        }

    private class Measure(val mm: Int?)

    /** Unos centímetros con un decimal como mucho: «45», «3,5», «3.5». Hasta tres cifras enteras: ya es un metro. */
    private val CENTIMETRES = Regex("""(\d{1,3})(?:[.,](\d))?""")

    private const val MM_PER_CM = 10
}

/** Lo que guarda «Guardar» del editor, todo junto (`UpdateDiscs`): el nombre del color y las dos medidas. */
internal data class DiscEdit(
    val name: DiscChange.ColorName,
    val diameter: DiscChange.Diameter,
    val thickness: DiscChange.Thickness,
)
