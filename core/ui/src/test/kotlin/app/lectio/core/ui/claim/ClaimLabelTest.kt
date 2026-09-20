package app.lectio.core.ui.claim

import app.lectio.core.designsystem.theme.ClaimKind
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldNotBeZero

/**
 * Las tres categorías de P2 (docs/00 §3) tienen cada una su texto corto y su categoría completa, y
 * ninguna comparte cadena con otra: si dos dijeran lo mismo, la etiqueta dejaría de clasificar.
 */
class ClaimLabelTest : StringSpec({

    "cada categoría tiene su texto corto y su descripción, distintos de los de las demás" {
        ClaimKind.entries.forEach { kind ->
            claimLabel(kind).shouldNotBeZero()
            claimDescription(kind).shouldNotBeZero()
        }
        ClaimKind.entries.map { claimLabel(it) }.distinct() shouldHaveSize ClaimKind.entries.size
        ClaimKind.entries.map { claimDescription(it) }.distinct() shouldHaveSize ClaimKind.entries.size
    }
})
