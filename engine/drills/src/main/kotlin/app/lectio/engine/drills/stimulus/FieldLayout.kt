package app.lectio.engine.drills.stimulus

import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.field.FieldGeometry
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.VisualFieldLevel
import kotlin.math.abs

/**
 * Dónde va cada palabra del campo visual en cada nivel (docs/07 §4). Todo se coloca por el centro
 * de la palabra y con el ancho reservado de [FieldGeometry.charWidthPx] por carácter, así que dos
 * palabras no se pisan aunque la fuente sea proporcional. La sonda va siempre a la excentricidad de
 * la escalera; lo que no cabe entero dentro de los márgenes no se pone.
 */
internal class FieldLayout(
    private val level: VisualFieldLevel,
    private val geometry: FieldGeometry,
) {
    /**
     * El estímulo de un ensayo con la sonda a [eccentricityDeg] grados hacia [side]. La sonda tiene
     * que caber entera dentro de los márgenes: quien pide una excentricidad que no cabe —un tope
     * mal calculado— recibe una excepción, no una palabra dibujada fuera de la pantalla.
     */
    fun place(
        side: Side,
        eccentricityDeg: Double,
        candidates: List<String>,
        draws: SeededDraws,
    ): FieldStimulus {
        val placer = Placer(level, geometry, candidates, draws)
        val sign = if (side == Side.RIGHT) 1.0 else -1.0
        val probeText = draws.pick(candidates)
        val probeOffset = sign * geometry.pxFor(eccentricityDeg)
        require(placer.fits(probeText, probeOffset, slackPx = FIT_SLACK_PX)) {
            "«$probeText» no cabe a $eccentricityDeg° hacia $side en esta pantalla"
        }
        val probe = placer.add(probeText, probeOffset)
        if (level.fullLine) {
            placer.fillLine(probe)
        } else {
            placer.zones(probe, sign, side, eccentricityDeg)
        }
        val sorted = placer.words.sortedBy { it.offsetPx }
        return FieldStimulus(
            levelName = level.name,
            fixationXPx = geometry.fixationXPx,
            side = side,
            eccentricityDeg = eccentricityDeg,
            words = sorted,
            probeIndex = sorted.indexOf(probe),
        )
    }

    companion object {
        private const val MAX_LINE_WORDS = 64

        /** El redondeo de ida y vuelta entre grados y píxeles en el tope exacto: una millonésima de píxel. */
        private const val FIT_SLACK_PX = 1e-6

        /**
         * La excentricidad más pequeña a la que la sonda —y su grupo, en D— no pisa la palabra que
         * el nivel pone sobre el punto de fijación (C y D). Sin nada en el centro, 0.
         */
        fun minEccentricityDeg(
            level: VisualFieldLevel,
            geometry: FieldGeometry,
        ): Double {
            if (!level.centerWord || level.fullLine) return 0.0
            val word = geometry.wordWidthPx(level.maxWordLength)
            val gap = level.gapChars * geometry.charWidthPx
            val mates = (level.wordsPerZone - 1) * (word + gap)
            return geometry.degreesFor(word / 2 + gap + mates + word / 2)
        }
    }

    /** Coloca palabras sin repetir ninguna y dentro de la superficie. */
    private class Placer(
        private val level: VisualFieldLevel,
        private val geometry: FieldGeometry,
        private val candidates: List<String>,
        private val draws: SeededDraws,
    ) {
        val words = ArrayList<FieldWord>()
        private val gap = level.gapChars * geometry.charWidthPx
        private val leftLimit = geometry.marginPx - geometry.fixationXPx
        private val rightLimit = geometry.widthPx - geometry.marginPx - geometry.fixationXPx

        fun width(text: String): Double = geometry.wordWidthPx(text.length)

        fun fits(
            text: String,
            offset: Double,
            slackPx: Double = 0.0,
        ): Boolean = offset - width(text) / 2 >= leftLimit - slackPx && offset + width(text) / 2 <= rightLimit + slackPx

        fun add(
            text: String,
            offset: Double,
        ): FieldWord = FieldWord(text, offset, geometry.degreesFor(offset)).also { words += it }

        fun fresh(): String {
            val used = words.mapTo(HashSet()) { it.text }
            return draws.pick(candidates.filter { it !in used })
        }

        /** Los niveles A–D: la zona de la sonda, el centro y la zona del otro lado. */
        fun zones(
            probe: FieldWord,
            sign: Double,
            side: Side,
            eccentricityDeg: Double,
        ) {
            // el compañero de grupo de la sonda va hacia dentro: la sonda queda en el extremo exterior
            if (level.wordsPerZone >= 2) inward(probe, sign)
            if (level.centerWord) center()
            if (level.oppositeFlanker) opposite(sign, side, eccentricityDeg)
        }

        private fun inward(
            outer: FieldWord,
            sign: Double,
        ) {
            val text = fresh()
            val offset = outer.offsetPx - sign * (width(outer.text) / 2 + gap + width(text) / 2)
            if (fits(text, offset) && clear(text, offset)) add(text, offset)
        }

        /** Una palabra sobre el punto de fijación: la que se mira. */
        private fun center() {
            add(fresh(), 0.0)
        }

        private fun opposite(
            sign: Double,
            side: Side,
            eccentricityDeg: Double,
        ) {
            val other = if (side == Side.RIGHT) Side.LEFT else Side.RIGHT
            val text = fresh()
            val deg = minOf(eccentricityDeg, geometry.maxEccentricityDeg(other, text.length))
            val offset = -sign * geometry.pxFor(deg)
            if (deg <= 0.0 || !fits(text, offset) || !clear(text, offset)) return
            val flanker = add(text, offset)
            if (level.wordsPerZone >= 2) inward(flanker, -sign)
        }

        /** Que [text] en [offset] deje un hueco con todo lo ya colocado. */
        private fun clear(
            text: String,
            offset: Double,
        ): Boolean = words.all { placed ->
            abs(placed.offsetPx - offset) >= (width(placed.text) + width(text)) / 2 + gap
        }

        /** Los niveles E–G: la línea entera, de la sonda hacia los dos márgenes. */
        fun fillLine(probe: FieldWord) {
            var edge = probe.offsetPx - width(probe.text) / 2
            while (words.size < MAX_LINE_WORDS) {
                val text = fresh()
                val offset = edge - gap - width(text) / 2
                if (!fits(text, offset)) break
                add(text, offset)
                edge = offset - width(text) / 2
            }
            edge = probe.offsetPx + width(probe.text) / 2
            while (words.size < MAX_LINE_WORDS) {
                val text = fresh()
                val offset = edge + gap + width(text) / 2
                if (!fits(text, offset)) break
                add(text, offset)
                edge = offset + width(text) / 2
            }
        }
    }
}
