package app.lectio.engine.drills.stimulus

import app.lectio.core.model.DrillType
import app.lectio.engine.drills.Fixtures
import app.lectio.engine.drills.SeededDraws
import app.lectio.engine.drills.field.Side
import app.lectio.engine.drills.levels.DrillLevels
import app.lectio.engine.drills.levels.OddOneOutLevel
import app.lectio.engine.drills.levels.VisualFieldLevel
import app.lectio.engine.drills.levels.WordGroupLevel
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.withClue
import io.kotest.common.ExperimentalKotest
import io.kotest.core.spec.style.StringSpec
import io.kotest.inspectors.forAll
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.doubles.shouldBeLessThan
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.long
import io.kotest.property.checkAll

/** Los generadores con semilla de los ocho ejercicios (docs/07 §4 y §5). */
@OptIn(ExperimentalKotest::class) // checkAll con PropTestConfig, que fija las iteraciones
class GeneratorsTest : StringSpec({
    val config = PropTestConfig(iterations = 300)
    val frame = Fixtures.frameNanosOf(60)
    val pool = Fixtures.POOL

    fun generator(
        type: DrillType,
        level: Int = 1,
    ) = StimulusGenerator.of(type, DrillLevels.params(type, level), pool, frame, Fixtures.PHONE)

    "el conjunto de palabras solo deja pasar palabras de letras y en minúsculas, sin repetir" {
        pool.words.forAll { word ->
            word.all(Char::isLetter).shouldBeTrue()
            word shouldBe word.lowercase()
        }
        pool.words shouldNotContain "Madrid"
        pool.words shouldNotContain "2026"
        pool.words shouldNotContain "medio-día"
        pool.words.distinct().size shouldBe pool.words.size
        pool.words shouldContain "árbol"
        pool.ofLength(3..3).forAll { it.length shouldBe 3 }
        shouldThrow<IllegalArgumentException> { WordPool(" ", listOf("casa")) }
    }

    "elemento distinto: todas iguales menos una, que difiere en una letra de su misma clase" {
        checkAll(config, Arb.long(), Arb.int(1..4), Arb.int(1..30)) { seed, level, frames ->
            val trial = generator(DrillType.ODD_ONE_OUT, level).generate(frames.toDouble(), null, SeededDraws(seed))
            val row = (trial.stimulus as WordRowStimulus).words
            val odd = trial.answer.expected.toInt() - 1
            row.size shouldBe (DrillLevels.params(DrillType.ODD_ONE_OUT, level) as OddOneOutLevel).elements
            val base = row[(odd + 1) % row.size]
            row.filterIndexed { i, _ -> i != odd }.forAll { it shouldBe base }
            val differences = row[odd].indices.filter { row[odd][it] != base[it] }
            row[odd].length shouldBe base.length
            differences.size shouldBe 1
            val at = differences.single()
            (base[at] in StimulusGenerator.VOWELS) shouldBe (row[odd][at] in StimulusGenerator.VOWELS)
            trial.answer.format shouldBe AnswerFormat.POSITION
            trial.stimulusFrames shouldBe listOf(frames)
        }
    }

    "palabra objetivo: la objetivo sale una vez, en la posición correcta, entre distractoras de su longitud" {
        checkAll(config, Arb.long(), Arb.int(1..4)) { seed, level ->
            val trial = generator(DrillType.TARGET_DETECTION, level).generate(10.0, null, SeededDraws(seed))
            val stimulus = trial.stimulus as WordRowStimulus
            val target = requireNotNull(stimulus.target)
            stimulus.words.count { it == target } shouldBe 1
            stimulus.words[trial.answer.expected.toInt() - 1] shouldBe target
            stimulus.words.distinct().size shouldBe stimulus.words.size
            stimulus.words.forAll { it.length shouldBe target.length }
            stimulus.description.startsWith("target=$target;").shouldBeTrue()
        }
    }

    "flash de números: n cifras, sin dos iguales seguidas; se teclean" {
        checkAll(config, Arb.long(), Arb.int(1..12)) { seed, count ->
            val trial = generator(DrillType.NUMBER_FLASH).generate(count.toDouble(), null, SeededDraws(seed))
            val symbols = (trial.stimulus as SymbolStimulus).symbols
            symbols.length shouldBe count
            symbols.all(Char::isDigit).shouldBeTrue()
            symbols.zipWithNext().none { (a, b) -> a == b }.shouldBeTrue()
            trial.answer.format shouldBe AnswerFormat.TYPED
            trial.answer.isCorrect(symbols.toList().joinToString(" ")).shouldBeTrue()
            trial.stimulusFrames shouldBe listOf(9) // 150 ms a 60 Hz
        }
    }

    "flash de letras: n letras distintas, ninguna de las que se confunden" {
        checkAll(config, Arb.long(), Arb.int(1..10)) { seed, count ->
            val trial = generator(DrillType.LETTER_FLASH).generate(count.toDouble(), null, SeededDraws(seed))
            val symbols = (trial.stimulus as SymbolStimulus).symbols
            symbols.length shouldBe count
            symbols.toSet().size shouldBe count
            symbols.forAll { it shouldBeIn StimulusGenerator.LETTERS.toList() }
            symbols.none { it in "AEIOULQÑWY" }.shouldBeTrue()
            trial.answer.isCorrect(symbols.lowercase()).shouldBeTrue()
        }
    }

    "recuento: una palabra sale tres veces, ninguna otra más de dos, y nunca dos iguales seguidas" {
        checkAll(config, Arb.long(), Arb.int(5..20), Arb.int(1..4)) { seed, length, level ->
            val trial = generator(DrillType.COUNTING, level).generate(length.toDouble(), null, SeededDraws(seed))
            val series = (trial.stimulus as WordSeriesStimulus).words
            series.size shouldBe length
            trial.stimulusFrames.size shouldBe length
            val counts = series.groupingBy { it }.eachCount()
            counts.getValue(trial.answer.expected) shouldBe 3
            counts.filterKeys { it != trial.answer.expected }.values.forAll { it shouldBeLessThanOrEqual 2 }
            series.zipWithNext().none { (a, b) -> a == b }.shouldBeTrue()
            trial.answer.options.size shouldBe 4
            trial.answer.options.forAll { (counts[it] ?: 0) shouldBeLessThanOrEqual 3 }
        }
        shouldThrow<IllegalArgumentException> {
            generator(DrillType.COUNTING).generate(4.0, null, SeededDraws(1L))
        }
    }

    "flash de grupo: se eligen las vistas entre el doble, y solo el conjunto exacto acierta" {
        checkAll(config, Arb.long(), Arb.int(1..8)) { seed, count ->
            val trial = generator(DrillType.WORD_GROUP_FLASH).generate(count.toDouble(), null, SeededDraws(seed))
            val shown = (trial.stimulus as WordGroupStimulus).words
            shown.distinct().size shouldBe count
            trial.answer.options.size shouldBe 2 * count
            trial.answer.options.toSet().containsAll(shown).shouldBeTrue()
            trial.answer.isCorrect(trial.answer.encodeSelection(shown.reversed())).shouldBeTrue()
            trial.answer.isCorrect(trial.answer.encodeSelection(shown.drop(1))).shouldBeFalse()
            // cada vista tiene una falsa de su longitud
            val foils = trial.answer.options - shown.toSet()
            foils.map { it.length }.sorted() shouldBe shown.map { it.length }.sorted()
        }
    }

    "campo visual: la sonda a la excentricidad pedida, todo dentro de la pantalla y sin pisarse" {
        val geometry = Fixtures.PHONE
        checkAll(config, Arb.long(), Arb.int(1..7), Arb.int(1..11)) { seed, level, halfDegrees ->
            val params = DrillLevels.params(DrillType.VISUAL_FIELD, level) as VisualFieldLevel
            val side = if (seed % 4 == 0L) Side.LEFT else Side.RIGHT
            val degrees = halfDegrees * 0.5
            val fits = degrees <= geometry.maxEccentricityDeg(side, params.maxWordLength) &&
                degrees >= FieldLayout.minEccentricityDeg(params, geometry)
            if (fits) {
                val trial = generator(DrillType.VISUAL_FIELD, level).generate(degrees, side, SeededDraws(seed))
                val stimulus = trial.stimulus as FieldStimulus
                val probe = stimulus.probe
                withClue(stimulus.description) {
                    probe.text shouldBe trial.answer.expected
                    probe.eccentricityDeg shouldBe ((if (side == Side.RIGHT) 1 else -1) * degrees plusOrMinus 1e-9)
                    stimulus.words.map { it.text }.distinct().size shouldBe stimulus.words.size
                    stimulus.words.forAll { word ->
                        val half = geometry.wordWidthPx(word.text.length) / 2
                        (geometry.fixationXPx + word.offsetPx - half >= geometry.marginPx - 1e-6).shouldBeTrue()
                        (geometry.fixationXPx + word.offsetPx + half <= geometry.widthPx - geometry.marginPx + 1e-6)
                            .shouldBeTrue()
                    }
                    stimulus.words.zipWithNext().forAll { (a, b) ->
                        val room = (geometry.wordWidthPx(a.text.length) + geometry.wordWidthPx(b.text.length)) / 2
                        (b.offsetPx - a.offsetPx >= room - 1e-6).shouldBeTrue()
                    }
                    trial.answer.options.size shouldBe 4
                    (trial.answer.options - probe.text).forAll { foil ->
                        stimulus.words.map { it.text } shouldNotContain foil
                    }
                    trial.side shouldBe side
                    trial.eccentricityDeg shouldBe degrees
                }
            }
        }
    }

    "campo visual por niveles: A sola, B con otra enfrente, C y D con una en el centro, E–G la línea" {
        fun words(
            level: Int,
            seed: Long = 3L,
        ) = (
            generator(
                DrillType.VISUAL_FIELD,
                level,
            ).generate(4.0, Side.RIGHT, SeededDraws(seed)).stimulus as FieldStimulus
            ).words
        words(1).size shouldBe 1
        words(2).size shouldBe 2
        words(2).count { it.offsetPx < 0 } shouldBe 1
        words(3).count { it.offsetPx == 0.0 } shouldBe 1
        // D: la sonda y su compañera por dentro, la del centro y, enfrente, lo que quepa
        val d = words(4)
        d.count { it.offsetPx == 0.0 } shouldBe 1
        d.count { it.offsetPx > 0 } shouldBe 2
        d.filter { it.offsetPx > 0 }.maxBy { it.offsetPx }.eccentricityDeg shouldBe (4.0 plusOrMinus 1e-9)
        (5..7).toList().forAll { level -> words(level).size shouldBeInRange 3..12 }
        // G es más densa que E: más palabras en la misma línea
        val seeds = 1L..50L
        (seeds.sumOf { words(7, it).size } > seeds.sumOf { words(5, it).size }).shouldBeTrue()
    }

    "columnas: dos columnas de palabras distintas, la guía salta al ritmo pedido y se pregunta por una vista" {
        checkAll(config, Arb.long(), Arb.int(1..4), Arb.int(6..60)) { seed, level, pace ->
            val trial = generator(DrillType.COLUMN_SWITCH, level).generate(pace.toDouble(), null, SeededDraws(seed))
            val stimulus = trial.stimulus as ColumnStimulus
            stimulus.words.size shouldBe 2 * stimulus.rows
            stimulus.words.distinct().size shouldBe stimulus.words.size
            trial.stimulusFrames shouldBe List(2 * stimulus.rows) { pace }
            stimulus.words shouldContain trial.answer.expected
            (trial.answer.options - trial.answer.expected).forAll { stimulus.words shouldNotContain it }
            stimulus.separationDeg!! shouldBe
                (Fixtures.PHONE.subtendedDegrees(stimulus.separationFraction * (1_080 - 48)) plusOrMinus 1e-9)
        }
    }

    "las cuatro opciones no se repiten, las falsas tienen la longitud de la correcta y su sitio es al azar" {
        listOf(DrillType.COUNTING, DrillType.VISUAL_FIELD, DrillType.COLUMN_SWITCH).forAll { type ->
            val parameter = when (type) {
                DrillType.COUNTING -> 9.0
                DrillType.VISUAL_FIELD -> 3.0
                else -> 18.0
            }
            val positions = IntArray(4)
            repeat(2_000) { i ->
                val trial = generator(type).generate(parameter, Side.RIGHT, SeededDraws.forTrial(20_260_923L, i))
                val options = trial.answer.options
                options.distinct().size shouldBe 4
                if (type != DrillType.COUNTING) options.forAll { it.length shouldBe trial.answer.expected.length }
                positions[options.indexOf(trial.answer.expected)]++
            }
            // χ² con 3 grados de libertad contra el reparto uniforme; 16,27 deja fuera un 0,1 %. Una
            // banda por posición de ±3 desviaciones (440–560) falla por azar con un 2 % de las semillas.
            val chiSquare = positions.sumOf { (it - 500.0) * (it - 500.0) / 500.0 }
            withClue("$type: la correcta cayó en cada posición ${positions.toList()} veces de 2.000") {
                chiSquare shouldBeLessThan 16.27
            }
        }
    }

    "misma semilla, mismo ensayo; y cada ejercicio devuelve su tipo de estímulo" {
        checkAll(PropTestConfig(iterations = 100), Arb.long()) { seed ->
            DrillType.entries.forAll { type ->
                val parameter = if (type == DrillType.COUNTING) 7.0 else 3.0
                val side = if (type == DrillType.VISUAL_FIELD) Side.RIGHT else null
                val a = generator(type).generate(parameter, side, SeededDraws(seed))
                val b = generator(type).generate(parameter, side, SeededDraws(seed))
                a shouldBe b
                a.stimulus.description shouldBe b.stimulus.description
            }
        }
        generator(
            DrillType.COUNTING,
        ).generate(7.0, null, SeededDraws(1L)).stimulus.shouldBeInstanceOf<WordSeriesStimulus>()
    }

    "un vector fijo: con la misma semilla, los mismos estímulos y opciones hoy y en cualquier versión" {
        // si cambia, cambian los estímulos de todas las semillas guardadas: se sube GENERATOR_VERSION. El de
        // la versión 2 (23-10-2026): las falsas parecidas cambiaron la palabra objetivo, el grupo, el campo
        // visual y las columnas, y nada más
        val parameters = mapOf(
            DrillType.ODD_ONE_OUT to 9.0,
            DrillType.TARGET_DETECTION to 12.0,
            DrillType.NUMBER_FLASH to 5.0,
            DrillType.LETTER_FLASH to 5.0,
            DrillType.COUNTING to 8.0,
            DrillType.WORD_GROUP_FLASH to 3.0,
            DrillType.VISUAL_FIELD to 3.0,
            DrillType.COLUMN_SWITCH to 18.0,
            DrillType.AGREEMENT to 12.0,
            DrillType.SCATTERED_SERIES to 20.0,
        )
        val vector = DrillType.entries.map { type ->
            val side = if (type == DrillType.VISUAL_FIELD) Side.RIGHT else null
            val trial = generator(type).generate(parameters.getValue(type), side, SeededDraws.forTrial(42L, 0))
            listOf(trial.stimulus.description, trial.answer.expected, trial.answer.options.joinToString(","))
        }
        vector shouldBe listOf(
            listOf(
                "words=pato pate pato pato",
                "2",
                "1,2,3,4",
            ),
            listOf(
                "target=fruta;words=fruta carta perla silla",
                "1",
                "1,2,3,4",
            ),
            listOf(
                "symbols=86068",
                "86068",
                "",
            ),
            listOf(
                "symbols=XZHVT",
                "XZHVT",
                "",
            ),
            listOf(
                "series=fruta tos tarde lobo tarde fruta lobo fruta",
                "fruta",
                "lobo,tos,fruta,tarde",
            ),
            listOf(
                "group=fruta lobo tarde",
                "fruta|tarde|lobo",
                "fecha,fruta,tarde,lado,tigre,lobo",
            ),
            listOf(
                "level=A;side=RIGHT;ecc=3.00;probe=0;words=fruta@+303.3px",
                "fruta",
                "silla,perla,carta,fruta",
            ),
            listOf(
                "rows=5;separation=0.40;guide=1.00;words=vaso lobo música sol papel fecha río pez pequeño escuela",
                "vaso",
                "niño,vaso,piso,vino",
            ),
            // los dos de docs/04 §8.2–§8.3, fijados el día en que entraron (21-10-2026)
            listOf(
                "phrase=las palabra;agrees=false;changed=0:NUMBER",
                "no",
                "yes,no",
            ),
            listOf(
                "grid=3x4;items=0@2,8@7,5@4,8@8,7@9,6@1,1@6,9@10",
                "8",
                "9,8,5,7",
            ),
        )
    }

    "una sonda que no cabe en la pantalla no se dibuja fuera: se rechaza" {
        val geometry = Fixtures.PHONE
        val level = DrillLevels.params(DrillType.VISUAL_FIELD, 1) as VisualFieldLevel
        val right = geometry.maxEccentricityDeg(Side.RIGHT, level.maxWordLength)
        val left = geometry.maxEccentricityDeg(Side.LEFT, level.maxWordLength)
        generator(DrillType.VISUAL_FIELD).generate(right, Side.RIGHT, SeededDraws(1L)) // en el tope exacto, sí
        generator(DrillType.VISUAL_FIELD).generate(left, Side.LEFT, SeededDraws(1L))
        shouldThrow<IllegalArgumentException> {
            generator(DrillType.VISUAL_FIELD).generate(right + 1.0, Side.RIGHT, SeededDraws(1L))
        }
        shouldThrow<IllegalArgumentException> {
            generator(DrillType.VISUAL_FIELD).generate(left + 1.0, Side.LEFT, SeededDraws(1L))
        }
    }

    "un conjunto sin bastantes palabras no genera ensayos a medias" {
        val tiny = WordPool("diminuto", listOf("sol", "mar", "luz"))
        shouldThrow<IllegalArgumentException> {
            StimulusGenerator.of(
                DrillType.TARGET_DETECTION,
                DrillLevels.params(DrillType.TARGET_DETECTION, 1),
                tiny,
                frame,
            )
        }
        shouldThrow<IllegalArgumentException> {
            StimulusGenerator.of(DrillType.WORD_GROUP_FLASH, WordGroupLevel(500, 3, 6), tiny, frame)
                .generate(2.0, null, SeededDraws(1L))
        }
        shouldThrow<IllegalArgumentException> {
            StimulusGenerator.of(DrillType.VISUAL_FIELD, DrillLevels.params(DrillType.VISUAL_FIELD, 1), pool, frame)
        }
    }
})
