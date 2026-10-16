package app.lectio.engine.adaptive

import app.lectio.core.model.TextGenre
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** La tabla de docs/07 §6 y sus reglas: acumulado para subir, seguido para proponer bajar, sin saltos. */
class LevelProgressionTest : StringSpec({

    val progression = LevelProgression()
    fun s(
        raw: Double,
        genre: TextGenre = TextGenre.DIVULGACION,
    ) = LevelSession(raw, genre)

    "las nueve filas de docs/07 §6, con cada nivel acumulando las palancas de los anteriores" {
        val table = LevelTable()
        table[1].presentation shouldBe LevelPresentation(1, 3, 400, 600, null, false)
        table[2].presentation shouldBe LevelPresentation(2, 3, 400, 600, null, false)
        table[3].presentation shouldBe LevelPresentation(2, 2, 400, 600, null, false)
        table[4].presentation shouldBe LevelPresentation(3, 2, 400, 600, null, false)
        table[5].presentation shouldBe LevelPresentation(3, 1, 400, 600, null, false)
        table[6].presentation shouldBe LevelPresentation(3, 1, 600, 900, null, true)
        table[7].presentation shouldBe LevelPresentation(3, 0, 600, 900, null, true)
        table[8].presentation shouldBe LevelPresentation(3, 0, 1_500, null, null, true)
        table[9].presentation shouldBe LevelPresentation(3, 0, 1_500, null, 0.65, true)

        table[1].criterion shouldBe UnlockCriterion(3, 0.85)
        table[4].criterion shouldBe UnlockCriterion(4, 0.85)
        table[5].criterion shouldBe UnlockCriterion(4, 0.82)
        table[6].criterion shouldBe UnlockCriterion(5, 0.82, minDistinctGenres = 2)
        table[7].criterion shouldBe UnlockCriterion(5, 0.80, requiresTransferTest = true)
        table[8].criterion shouldBe UnlockCriterion(5, 0.80)
        withClue("el nivel 9 no tiene final: se mantiene y se mide") { table[9].criterion shouldBe null }
    }

    "cada nivel cambia una sola palanca respecto al anterior, y ninguna es el WPM" {
        val levels = LevelTable().levels
        levels.zipWithNext().forEach { (a, b) ->
            val pa = a.presentation
            val pb = b.presentation
            val changed = listOf(
                pa.wordsPerFixation != pb.wordsPerFixation,
                pa.guideLevel != pb.guideLevel,
                pa.chunkWordsMin != pb.chunkWordsMin || pa.chunkWordsMax != pb.chunkWordsMax,
                pa.minDifficulty != pb.minDifficulty,
            ).count { it }
            withClue("del nivel ${a.id} al ${b.id}") { changed shouldBe 1 }
        }
    }

    "el criterio es acumulado: tres sesiones ≥ 85 % desbloquean aunque no sean seguidas" {
        val sesiones = listOf(s(0.90), s(0.70), s(0.86), s(0.75), s(0.85))

        val v = progression.evaluate(1, sesiones, transferTestPassed = false)
        v.qualifying shouldBe 3
        v.needed shouldBe 3
        v.unlockNext shouldBe true
    }

    "con dos de tres, todavía no, y el veredicto dice cuántas van" {
        val v = progression.evaluate(1, listOf(s(0.90), s(0.70), s(0.86), s(0.84)), transferTestPassed = false)

        v.qualifying shouldBe 2
        v.unlockNext shouldBe false
    }

    "el nivel 6 pide dos géneros distintos entre las sesiones que cuentan" {
        val unGenero = List(5) { s(0.85, TextGenre.DIVULGACION) }
        val dosGeneros = unGenero.dropLast(1) + s(0.85, TextGenre.NARRATIVA_SENCILLA)
        val elOtroNoCuenta = unGenero + s(0.50, TextGenre.NARRATIVA_SENCILLA)

        progression.evaluate(6, unGenero, false).let {
            it.distinctGenres shouldBe 1
            it.genresNeeded shouldBe 2
            it.unlockNext shouldBe false
        }
        progression.evaluate(6, dosGeneros, false).unlockNext shouldBe true
        withClue("un género solo cuenta si su sesión llega al umbral") {
            progression.evaluate(6, elOtroNoCuenta, false).distinctGenres shouldBe 1
        }
    }

    "el nivel 7 pide además una prueba de transferencia: sin ella no se desbloquea, y el veredicto lo dice" {
        val cinco = List(5) { s(0.85) }

        progression.evaluate(7, cinco, transferTestPassed = false).let {
            it.qualifying shouldBe 5
            it.transferMissing shouldBe true
            it.unlockNext shouldBe false
        }
        progression.evaluate(7, cinco, transferTestPassed = true).let {
            it.transferMissing shouldBe false
            it.unlockNext shouldBe true
        }
    }

    "el nivel 9 no se desbloquea nunca: no hay nada después" {
        val v = progression.evaluate(9, List(20) { s(1.0) }, transferTestPassed = true)

        v.needed shouldBe 0
        v.unlockNext shouldBe false
    }

    "bajar se propone con tres sesiones seguidas por debajo del 70 %, no acumuladas" {
        progression.evaluate(3, listOf(s(0.6), s(0.6), s(0.6)), false).proposeDemotion shouldBe true
        progression.evaluate(3, listOf(s(0.6), s(0.9), s(0.6), s(0.6)), false).proposeDemotion shouldBe false
        progression.evaluate(3, listOf(s(0.6), s(0.6), s(0.6), s(0.9)), false).proposeDemotion shouldBe false
        withClue("justo el 70 % no está por debajo") {
            progression.evaluate(3, listOf(s(0.7), s(0.6), s(0.6)), false).proposeDemotion shouldBe false
        }
    }

    "la racha para bajar es la que pasa quien llama: una sesión del programa en otro nivel la corta" {
        // docs/10 §91 ✅ y docs/07 §6 «Bajar»: «tres sesiones del programa seguidas». Las tres malas
        // siguen en el acumulado del nivel, pero si después se leyó en otro nivel la cola seguida está
        // vacía y no se propone bajar.
        val tresMalas = listOf(s(0.6), s(0.6), s(0.6))

        withClue("racha cortada por una sesión de otro nivel: no se propone bajar") {
            progression.evaluate(3, tresMalas, false, streak = emptyList()).proposeDemotion shouldBe false
        }
        withClue("con dos seguidas tras la vuelta, tampoco: hacen falta tres") {
            progression.evaluate(3, tresMalas, false, streak = tresMalas.takeLast(2)).proposeDemotion shouldBe false
        }
        withClue("con la racha entera, sí") {
            progression.evaluate(3, tresMalas, false, streak = tresMalas).proposeDemotion shouldBe true
        }
        withClue("por defecto la racha son las propias sesiones, como antes (docs/10 §91b)") {
            progression.evaluate(3, tresMalas, false).proposeDemotion shouldBe true
        }
        withClue("la racha no toca el acumulado para subir: sigue sobre las sesiones del nivel") {
            progression.evaluate(3, List(3) { s(0.9) }, false, streak = emptyList()).let {
                it.qualifying shouldBe 3
                it.unlockNext shouldBe true
                it.proposeDemotion shouldBe false
            }
        }
    }

    "un nivel que no existe se rechaza" {
        shouldThrow<IllegalArgumentException> { progression.evaluate(0, emptyList(), false) }
        shouldThrow<IllegalArgumentException> { progression.evaluate(10, emptyList(), false) }
    }

    "una tabla mal formada no se construye" {
        val levels = LevelTable().levels
        shouldThrow<IllegalArgumentException> { LevelTable(levels.dropLast(1)) }
        shouldThrow<IllegalArgumentException> { LevelTable(levels.reversed()) }
    }
})
