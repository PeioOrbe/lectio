package app.lectio.feature.comprehension

import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.UserPreferences
import app.lectio.engine.adaptive.AdjustmentReason
import app.lectio.engine.adaptive.Estimate
import app.lectio.engine.adaptive.FatigueAdvice
import app.lectio.engine.adaptive.Lever
import app.lectio.engine.adaptive.PlateauAdvice
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Exhaustive
import io.kotest.property.checkAll
import io.kotest.property.exhaustive.enum

/**
 * Lo que «Qué cambia» dice de cada motivo, cada consejo y cada nivel (docs/07 §7.4, docs/04
 * §6.3–6.5), como datos: qué cadena y con qué números. Los números son los del snapshot de la
 * sesión —los que usó el controlador— y no los ajustes de hoy.
 */
class AdjustmentTextsTest : StringSpec({

    val snapshot = SessionConfigSnapshot.of(UserPreferences(), "NONE", orpAbSeed = null)

    @Suppress("LongParameterList") // cada parte del ajuste con su nombre; cada caso pone solo las suyas
    fun change(
        reason: AdjustmentReason = AdjustmentReason.RULE_HOLD,
        before: Int = 300,
        after: Int = 300,
        sustainable: Estimate? = null,
        curveActive: Boolean = false,
        observations: Int = 3,
        probeWpm: Int? = null,
        fatigue: FatigueAdvice = FatigueAdvice.NONE,
        plateau: List<PlateauAdvice> = emptyList(),
        notInCurve: NotInCurve? = null,
    ) = TargetChange(
        reason = reason, targetBefore = before, targetAfter = after, sustainable = sustainable,
        curveActive = curveActive, observationCount = observations, probeWpm = probeWpm,
        fatigueAdvice = fatigue, plateauAdvice = plateau, thresholds = thresholdsOf(snapshot),
        notInCurve = notInCurve,
    )

    "el objetivo se enseña como antes → después, o sin cambio si no se movió" {
        targetLine(change(before = 420, after = 440)) shouldBe
            UiLine(R.string.adjustment_target_changed, listOf(420, 440))
        targetLine(change(before = 420, after = 420)) shouldBe UiLine(R.string.adjustment_target_same, listOf(420))
    }

    "sin observación a propósito no se dice que no se midiera: la lectura en columnas sí se corrige" {
        // `feedsCurve` deja fuera de la curva la lectura en columnas y las medidas (docs/09 G98). El motivo
        // del motor sigue siendo NOT_MEASURED —no hay observación—, pero la frase describe eso y no otra cosa.
        reasonLine(change(AdjustmentReason.NOT_MEASURED, notInCurve = NotInCurve.COLUMNS)) shouldBe
            UiLine(R.string.adjustment_reason_columns)
        reasonLine(change(AdjustmentReason.NOT_MEASURED, notInCurve = NotInCurve.NOT_TRAINING)) shouldBe
            UiLine(R.string.adjustment_reason_not_in_curve)
        withClue("y cuando de verdad no se midió nada, la frase de siempre") {
            reasonLine(change(AdjustmentReason.NOT_MEASURED)) shouldBe UiLine(R.string.adjustment_reason_not_measured)
        }
    }

    "cada motivo tiene su frase, con los umbrales del snapshot en porcentaje entero" {
        // UserPreferences: subir con 3 sesiones ≥ 90 %, bajar por debajo del 80 %, objetivo 85 %
        reasonLine(change(AdjustmentReason.NOT_MEASURED)) shouldBe UiLine(R.string.adjustment_reason_not_measured)
        reasonLine(change(AdjustmentReason.RULE_INCREASE)) shouldBe
            UiLine(R.string.adjustment_reason_rule_increase, listOf(3, 90))
        reasonLine(change(AdjustmentReason.RULE_HOLD)) shouldBe
            UiLine(R.string.adjustment_reason_rule_hold, listOf(80, 3, 90))
        reasonLine(change(AdjustmentReason.RULE_DECREASE, before = 300, after = 285)) shouldBe
            UiLine(R.string.adjustment_reason_rule_decrease, listOf(80))
        reasonLine(change(AdjustmentReason.CURVE)) shouldBe UiLine(R.string.adjustment_reason_curve, listOf(85))
        reasonLine(change(AdjustmentReason.CURVE_CAPPED)) shouldBe
            UiLine(R.string.adjustment_reason_curve_capped, listOf(15))
        // la exploración de la oleada 3, apagada por defecto: si se enciende, dice su disparador
        reasonLine(change(AdjustmentReason.CURVE_EXPLORE)) shouldBe
            UiLine(R.string.adjustment_reason_curve_explore, listOf(3, 90))
        reasonLine(change(AdjustmentReason.FATIGUE_HOLD)) shouldBe UiLine(R.string.adjustment_reason_fatigue_hold)
        reasonLine(change(AdjustmentReason.FATIGUE_BRAKE)) shouldBe
            UiLine(R.string.adjustment_reason_fatigue_brake, listOf(90))
        reasonLine(change(AdjustmentReason.PROBE_RESULT)) shouldBe UiLine(R.string.adjustment_reason_probe_result)
        reasonLine(change(AdjustmentReason.TARGET_UNREACHABLE)) shouldBe
            UiLine(R.string.adjustment_reason_target_unreachable, listOf(85))
    }

    "un motivo que esta versión no interpreta cae en la frase neutra, y solo él" {
        reasonLine(change(AdjustmentReason.UNKNOWN)) shouldBe UiLine(R.string.adjustment_reason_unknown)
        checkAll(Exhaustive.enum<AdjustmentReason>()) { reason ->
            val neutral = reasonLine(change(reason)).res == R.string.adjustment_reason_unknown
            withClue("$reason con la frase neutra en vez de la suya") {
                neutral shouldBe (reason == AdjustmentReason.UNKNOWN)
            }
        }
    }

    "bajar con el objetivo ya en el mínimo de los ajustes no dice que baja" {
        // el controlador recorta al suelo y conserva el motivo: «sin cambio» y «el objetivo baja» a la vez es falso
        reasonLine(change(AdjustmentReason.RULE_DECREASE, before = 100, after = 100)) shouldBe
            UiLine(R.string.adjustment_reason_rule_decrease_floor, listOf(80))
        // un mínimo subido en Ajustes por encima del objetivo lo sube, con el mismo motivo
        reasonLine(change(AdjustmentReason.RULE_DECREASE, before = 150, after = 200)) shouldBe
            UiLine(R.string.adjustment_reason_rule_decrease_floor, listOf(80))
        reasonLine(change(AdjustmentReason.RULE_DECREASE, before = 110, after = 100)) shouldBe
            UiLine(R.string.adjustment_reason_rule_decrease, listOf(80))
    }

    "la velocidad sostenible va siempre con su incertidumbre y con el objetivo de comprensión" {
        // docs/10 §125b: «435 ±38» es más honesto y más informativo que «435»
        sustainableLine(change(sustainable = Estimate(435, 38), curveActive = true)) shouldBe
            UiLine(R.string.adjustment_sustainable_value, listOf(435, 38, 85))
    }

    "sin estimación se dice por qué: sin curva, cuántas observaciones faltan; con curva, que no se alcanza" {
        sustainableLine(change(curveActive = false, observations = 3)) shouldBe
            UiLine(R.string.adjustment_sustainable_pending, listOf(8, 3))
        sustainableLine(change(AdjustmentReason.TARGET_UNREACHABLE, curveActive = true)) shouldBe
            UiLine(R.string.adjustment_sustainable_unreachable)
    }

    "el sondeo se anuncia con su WPM y el 15 % por encima de la sostenible" {
        probeLine(change()).shouldBeNull()
        probeLine(change(probeWpm = 500)) shouldBe UiLine(R.string.adjustment_probe, listOf(500, 15))
    }

    "el consejo de fatiga: acortar a las tres, descansar a las seis, con el umbral de la escala" {
        fatigueLine(change()).shouldBeNull()
        fatigueLine(change(fatigue = FatigueAdvice.SHORTEN_SESSION)) shouldBe
            UiLine(R.string.adjustment_fatigue_shorten, listOf(3, 7))
        fatigueLine(change(fatigue = FatigueAdvice.REST_TWO_DAYS)) shouldBe
            UiLine(R.string.adjustment_fatigue_rest, listOf(6, 7))
    }

    "los consejos de meseta salen en el orden del documento, con la palanca concreta" {
        plateauLines(change()).shouldBeEmpty()
        val advice = listOf(
            PlateauAdvice.Probe,
            PlateauAdvice.ChangeLever(Lever.WORDS_PER_FIXATION, 2, 3),
            PlateauAdvice.ChangeGenre,
            PlateauAdvice.Rest,
        )
        plateauLines(change(plateau = advice)) shouldContainExactly listOf(
            UiLine(R.string.adjustment_plateau_header, listOf(8)),
            UiLine(R.string.adjustment_plateau_probe, listOf(15)),
            UiLine(R.string.adjustment_plateau_words, listOf(2, 3)),
            UiLine(R.string.adjustment_plateau_genre),
            UiLine(R.string.adjustment_plateau_rest),
        )
        plateauLines(change(plateau = listOf(PlateauAdvice.ChangeLever(Lever.GUIDE_LEVEL, 2, 1)))).last() shouldBe
            UiLine(R.string.adjustment_plateau_guide, listOf(2, 1))
    }

    "el nivel: x de n sesiones ≥ Y %, géneros si los pide, la transferencia que falta y el desbloqueado" {
        val level = LevelStatus(
            levelId = 6, qualifying = 3, needed = 5, minComprehensionRaw = 0.82, distinctGenres = 1,
            genresNeeded = 2, transferMissing = false, unlockedLevelId = null, demotion = null,
        )
        levelLines(level) shouldContainExactly listOf(
            UiLine(R.string.adjustment_level_progress, listOf(6, 3, 5, 82)),
            UiLine(R.string.adjustment_level_genres, listOf(1, 2)),
        )
        levelLines(level.copy(levelId = 7, transferMissing = true, genresNeeded = 1)).last() shouldBe
            UiLine(R.string.adjustment_level_transfer)
        levelLines(level.copy(levelId = 2, genresNeeded = 1, unlockedLevelId = 3)).last() shouldBe
            UiLine(R.string.adjustment_level_unlocked, listOf(3))
        withClue("el nivel 9 no tiene final: se mantiene y se mide") {
            levelLines(level.copy(levelId = 9, minComprehensionRaw = null, genresNeeded = 1)) shouldContainExactly
                listOf(UiLine(R.string.adjustment_level_final, listOf(9)))
        }
    }

    "la propuesta de bajar dice el umbral, la racha y a qué nivel, y después lo que se respondió" {
        val level = LevelStatus(
            levelId = 4, qualifying = 1, needed = 4, minComprehensionRaw = 0.85, distinctGenres = 1,
            genresNeeded = 1, transferMissing = false, unlockedLevelId = null,
            demotion = DemotionProposal(toLevelId = 3, thresholdRaw = 0.70, streak = 3),
        )
        demotionLine(level) shouldBe UiLine(R.string.adjustment_demotion_proposal, listOf(70, 3, 3))
        demotionLine(level.copy(demotion = level.demotion!!.copy(choice = DemotionChoice.DEMOTED))) shouldBe
            UiLine(R.string.adjustment_demotion_accepted, listOf(3))
        demotionLine(level.copy(demotion = level.demotion!!.copy(choice = DemotionChoice.STAYED))) shouldBe
            UiLine(R.string.adjustment_demotion_declined, listOf(4))
        demotionLine(level.copy(demotion = null)).shouldBeNull()
    }

    "los retrocesos van con su tasa por cada 100 palabras, y nada donde el modo no los registra" {
        backtrackLine(Backtracks(count = 4, per100Words = 0.9)) shouldBe
            UiLine(R.string.adjustment_backtracks, listOf(4, 0.9))
        backtrackLine(null).shouldBeNull()
    }

    "la fatiga declarada lleva las escalas que se preguntaron, en el orden de la pantalla de fatiga" {
        // docs/07 §7.4: «Fatiga visual 3 · mental 5»
        declaredFatigueParts(DeclaredFatigue(3, 5, 6, 7, 2)) shouldContainExactly listOf(
            UiLine(R.string.adjustment_declared_visual, listOf(3)),
            UiLine(R.string.adjustment_declared_mental, listOf(5)),
            UiLine(R.string.adjustment_declared_difficulty, listOf(6)),
            UiLine(R.string.adjustment_declared_concentration, listOf(7)),
            UiLine(R.string.adjustment_declared_subvocalization, listOf(2)),
        )
        withClue("una escala que no se preguntó no sale, ni como cero") {
            declaredFatigueParts(DeclaredFatigue(3, 5, 6, 7, null)).map { it.res } shouldContainExactly listOf(
                R.string.adjustment_declared_visual,
                R.string.adjustment_declared_mental,
                R.string.adjustment_declared_difficulty,
                R.string.adjustment_declared_concentration,
            )
            declaredFatigueParts(DeclaredFatigue(3, 5, null, null, null)).map { it.res } shouldContainExactly
                listOf(R.string.adjustment_declared_visual, R.string.adjustment_declared_mental)
        }
        withClue("sin informe se dice, y no se deja un hueco") {
            declaredFatigueParts(null) shouldContainExactly listOf(UiLine(R.string.adjustment_declared_none))
        }
    }
})
