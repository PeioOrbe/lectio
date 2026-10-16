package app.lectio.domain

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.time.Instant

/** «Hubo actividad» con dos bases (G712): el máximo de las que tienen algo, y null solo si ninguna tiene nada. */
class LatestActivityTest : StringSpec({

    fun source(at: Instant?) = object : LastActivitySource {
        override suspend fun lastActivityAt(): Instant? = at
    }

    "un día solo de gimnasio cuenta: la fuerza manda si la lectura no tiene nada" {
        val gimnasio = Instant.parse("2026-10-16T19:00:00Z")
        LatestActivity(source(null), source(gimnasio)).lastActivityAt() shouldBe gimnasio
    }

    "sin nada en ninguna base, null: no es un cero ni el 1970" {
        LatestActivity(source(null), source(null)).lastActivityAt().shouldBeNull()
        LatestActivity().lastActivityAt().shouldBeNull()
    }

    "es el máximo de las que tienen algo, sea cual sea su orden" {
        checkAll(Arb.list(Arb.long(0L..4_000_000_000_000L).orNull(), 0..5)) { millis ->
            val instants = millis.map { it?.let(Instant::ofEpochMilli) }
            LatestActivity(*instants.map(::source).toTypedArray()).lastActivityAt() shouldBe
                instants.filterNotNull().maxOrNull()
        }
    }
})
