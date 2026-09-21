package app.lectio.engine.adaptive

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** Las filas de docs/04 §6.3: subir con la racha, mantener entre umbrales, bajar por debajo, nada sin medida. */
class FallbackRulesTest : StringSpec({

    val snapshot = Fixtures.snapshot
    val base = AdaptiveState.initial(startTargetWpm = 400, comprehensionTarget = snapshot.comprehensionTarget)

    "≥ 90 % en tres sesiones seguidas: +5 %" {
        val estado = base.copy(lastComprehension = 0.92, consecutiveHighComprehension = 3)

        FallbackRules.adjust(estado, snapshot) shouldBe RuleDecision(420, AdjustmentReason.RULE_INCREASE)
    }

    "≥ 90 % pero solo dos sesiones: todavía no" {
        val estado = base.copy(lastComprehension = 0.92, consecutiveHighComprehension = 2)

        FallbackRules.adjust(estado, snapshot) shouldBe RuleDecision(400, AdjustmentReason.RULE_HOLD)
    }

    "entre el 80 % y el 90 %: se mantiene" {
        val estado = base.copy(lastComprehension = 0.85, consecutiveHighComprehension = 0)

        FallbackRules.adjust(estado, snapshot) shouldBe RuleDecision(400, AdjustmentReason.RULE_HOLD)
    }

    "justo en el 80 %: se mantiene, porque el umbral de bajar es estricto" {
        val estado = base.copy(lastComprehension = 0.80)

        FallbackRules.adjust(estado, snapshot).reason shouldBe AdjustmentReason.RULE_HOLD
    }

    "por debajo del 80 %: −7,5 %" {
        val estado = base.copy(lastComprehension = 0.75)

        FallbackRules.adjust(estado, snapshot) shouldBe RuleDecision(370, AdjustmentReason.RULE_DECREASE)
    }

    "sin ninguna comprensión medida en el bucket no hay base para mover nada" {
        FallbackRules.adjust(base, snapshot) shouldBe RuleDecision(400, AdjustmentReason.NOT_MEASURED)
    }

    "los umbrales se leen del snapshot de la sesión, no de los ajustes de hoy" {
        val estado = base.copy(lastComprehension = 0.92, consecutiveHighComprehension = 2)
        val conDosSesiones = snapshot.copy(sessionsBeforeIncrease = 2, increasePercent = 0.10)

        FallbackRules.adjust(estado, conDosSesiones) shouldBe RuleDecision(440, AdjustmentReason.RULE_INCREASE)
    }
})
