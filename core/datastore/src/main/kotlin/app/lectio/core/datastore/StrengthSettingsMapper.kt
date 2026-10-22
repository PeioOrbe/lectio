package app.lectio.core.datastore

import app.lectio.core.model.DiscSpec
import app.lectio.core.model.StrengthPreferences

/**
 * Traducción entre `strength_settings.pb` ([StrengthSettings]) y [StrengthPreferences], como [PreferencesMapper]
 * con los ajustes de la lectura. Un campo ausente toma el valor de `StrengthPreferences()`, que es la única fuente
 * de los valores de fábrica (docs/09 G759): aquí no se escribe ninguno.
 *
 * **Traduce, no acota.** Un número fuera de `StrengthLimits` va y vuelve tal cual, y dos lados del vídeo cruzados
 * también; dejarlos dentro y en su orden es de `StrengthPreferences.coherent()`, que aplica [DataStoreStrengthSettings]
 * al leer y al guardar. Así cada regla vive en un solo sitio.
 *
 * Lo único que hace además no es acotar, sino no inventar:
 * - **Sin discos guardados, el inventario es el de fábrica**, como en `coherent()`: un inventario vacío no lo elige
 *   nadie, porque sin discos no se lee ninguna carga. Vale también cuando no queda ninguno tras el punto siguiente.
 * - **Un disco guardado sin peso o sin cuenta se descarta.** Leerlo obligaría a poner un número que no está, y un
 *   número de relleno en el inventario es un disco inventado: el detector podría leer en la barra un peso que el
 *   usuario no tiene, o dejar de leer uno que sí tiene. [toProto] escribe siempre los dos, así que solo pasa con un
 *   fichero que no salió de aquí, y no se avisa.
 */
internal object StrengthSettingsMapper {
    fun toPreferences(s: StrengthSettings): StrengthPreferences {
        val d = StrengthPreferences()
        return StrengthPreferences(
            setClosingPauseMillis = if (s.hasSetClosingPauseMillis()) {
                s.setClosingPauseMillis
            } else {
                d.setClosingPauseMillis
            },
            exerciseDoubtThreshold = if (s.hasExerciseDoubtThreshold()) {
                s.exerciseDoubtThreshold
            } else {
                d.exerciseDoubtThreshold
            },
            repDoubtThreshold = if (s.hasRepDoubtThreshold()) s.repDoubtThreshold else d.repDoubtThreshold,
            // El 15 y no el 14, que era el de la lectura por color y está reservado (capa C2a).
            loadDoubtThreshold = if (s.hasLoadDoubtThresholdV2()) s.loadDoubtThresholdV2 else d.loadDoubtThreshold,
            maxRestDoubts = if (s.hasMaxRestDoubts()) s.maxRestDoubts else d.maxRestDoubts,
            reconciliationToleranceMillis = if (s.hasReconciliationToleranceMillis()) {
                s.reconciliationToleranceMillis
            } else {
                d.reconciliationToleranceMillis
            },
            barWeightKg = if (s.hasBarWeightKg()) s.barWeightKg else d.barWeightKg,
            discs = s.discsList.mapNotNull { discOf(it) }.ifEmpty { d.discs },
            bodyWeightValidityDays = if (s.hasBodyWeightValidityDays()) {
                s.bodyWeightValidityDays
            } else {
                d.bodyWeightValidityDays
            },
            oneRmFormulaId = if (s.hasOneRmFormulaId()) s.oneRmFormulaId else d.oneRmFormulaId,
            videoLongSidePx = if (s.hasVideoLongSidePx()) s.videoLongSidePx else d.videoLongSidePx,
            videoShortSidePx = if (s.hasVideoShortSidePx()) s.videoShortSidePx else d.videoShortSidePx,
            videoFps = if (s.hasVideoFps()) s.videoFps else d.videoFps,
            videoBitrateBps = if (s.hasVideoBitrateBps()) s.videoBitrateBps else d.videoBitrateBps,
        )
    }

    /**
     * Escribe todos los campos, también los que valen lo de fábrica, como [PreferencesMapper]: lo guardado se queda
     * como se guardó aunque otra versión cambie un valor de fábrica. Y todos los discos, en su orden.
     */
    fun toProto(p: StrengthPreferences): StrengthSettings = strengthSettings {
        setClosingPauseMillis = p.setClosingPauseMillis
        exerciseDoubtThreshold = p.exerciseDoubtThreshold
        repDoubtThreshold = p.repDoubtThreshold
        loadDoubtThresholdV2 = p.loadDoubtThreshold
        maxRestDoubts = p.maxRestDoubts
        reconciliationToleranceMillis = p.reconciliationToleranceMillis
        barWeightKg = p.barWeightKg
        discs.addAll(p.discs.map { storedOf(it) })
        bodyWeightValidityDays = p.bodyWeightValidityDays
        oneRmFormulaId = p.oneRmFormulaId
        videoLongSidePx = p.videoLongSidePx
        videoShortSidePx = p.videoShortSidePx
        videoFps = p.videoFps
        videoBitrateBps = p.videoBitrateBps
    }

    /**
     * Un disco guardado, o null si le falta el peso o la cuenta (ver arriba). El nombre ausente es `""`, «sin
     * nombrar»; el color y las medidas ausentes son null, «sin fotografiar» y «sin medir», y no el 0 que proto3 da por
     * un número que falta: el 0 es un color, y una medida de 0 no es una medida que falte.
     */
    private fun discOf(stored: StrengthDisc): DiscSpec? {
        if (!stored.hasWeightKg() || !stored.hasCount()) return null
        return DiscSpec(
            weightKg = stored.weightKg,
            count = stored.count,
            colorName = if (stored.hasColorName()) stored.colorName else "",
            colorArgb = stored.colorArgb.takeIf { stored.hasColorArgb() },
            diameterMm = stored.diameterMm.takeIf { stored.hasDiameterMm() },
            thicknessMm = stored.thicknessMm.takeIf { stored.hasThicknessMm() },
        )
    }

    /**
     * Un disco tal como se guarda: el peso, la cuenta y el nombre, siempre; el color y las medidas, solo si los hay.
     * Lo que vale null no se escribe, porque en el fichero su ausencia es la única forma de decir «sin fotografiar» o
     * «sin medir»: un 0 escrito se leería como un color o como una medida.
     */
    private fun storedOf(disc: DiscSpec): StrengthDisc = strengthDisc {
        weightKg = disc.weightKg
        count = disc.count
        colorName = disc.colorName
        disc.colorArgb?.let { colorArgb = it }
        disc.diameterMm?.let { diameterMm = it }
        disc.thicknessMm?.let { thicknessMm = it }
    }
}
