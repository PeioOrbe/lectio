package app.lectio.data.library

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.lectio.core.database.LectioDatabase
import app.lectio.core.database.entity.SessionEntity
import app.lectio.core.model.AssignedBy
import app.lectio.core.model.ImportProvenance
import app.lectio.core.model.ReadingMode
import app.lectio.core.model.SegmentKind
import app.lectio.core.model.SessionConfigSnapshot
import app.lectio.core.model.SessionOrigin
import app.lectio.core.model.SessionPlanKind
import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextGenre
import app.lectio.core.model.TextRecord
import app.lectio.core.model.TextSegmentRecord
import app.lectio.core.model.TextSource
import app.lectio.core.model.TextStyles
import app.lectio.core.model.UserPreferences
import app.lectio.domain.TextBodyMissingException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.assertions.throwables.shouldThrowAny
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.orNull
import io.kotest.property.checkAll
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * La biblioteca sobre Room y ficheros (docs/03 §2.1): el texto, sus segmentos, sus notas y su
 * bibliografía se guardan todo o nada, un texto con sesiones se quita y se conserva, uno sin ellas se
 * borra entero, y un género puesto a mano pasa a `USER` (docs/05 §6).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class FileTextRepositoryTest {
    private lateinit var db: LectioDatabase
    private lateinit var dir: File
    private lateinit var repository: FileTextRepository

    @Before
    fun open() {
        val context: Context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, LectioDatabase::class.java).allowMainThreadQueries().build()
        dir = File(context.cacheDir, "repo-test").also {
            it.deleteRecursively()
            it.mkdirs()
        }
        repository = FileTextRepository(dir, db.textDao(), UnconfinedTestDispatcher())
    }

    @After
    fun close() = db.close()

    /** Lo que queda tras restaurar desde la nube: la fila está y el fichero no (docs/03 §5.1). */
    @Test
    fun reponeElCuerpoCuandoLaFilaEstaYElFicheroFalta() = runTest {
        repository.save(record, "Texto limpio.", notes = listOf("1 Una nota."), bibliography = listOf("García (1998)."))
        File(dir, "texts/t1.txt").delete()
        File(dir, "texts/t1.notes.txt").delete()

        repository.restoreContent("t1", "Texto limpio.", listOf("1 Una nota."), listOf("García (1998).")) shouldBe true
        repository.content("t1") shouldBe "Texto limpio."
        repository.notes("t1") shouldBe listOf("1 Una nota.")
        // la bibliografía no se había perdido: no se toca lo que está
        repository.bibliography("t1") shouldBe listOf("García (1998).")
    }

    /**
     * Restaurado desde la nube y sin reimportar (docs/03 §5.1): la fila está y el fichero no. El fallo tiene
     * tipo propio y nombra el texto, para que el lector diga que falta el cuerpo y no que la sesión se
     * cerró (docs/00 P1). Un texto sin fila sigue siendo otro fallo.
     */
    @Test
    fun unaFilaSinSuFicheroLanzaTextBodyMissingException() = runTest {
        repository.save(record, "Texto limpio.")
        File(dir, "texts/t1.txt").delete()

        shouldThrow<TextBodyMissingException> { repository.content("t1") }.textId shouldBe "t1"
        val missingRow = shouldThrowAny { repository.content("no-existe") }
        (missingRow is TextBodyMissingException).shouldBeFalse()

        // reimportar el original lo repone, y ya se lee
        repository.restoreContent("t1", "Texto limpio.") shouldBe true
        repository.content("t1") shouldBe "Texto limpio."
    }

    @Test
    fun noRepisaElCuerpoDeUnTextoQueSiTieneSuFichero() = runTest {
        repository.save(record, "Texto limpio.")
        repository.restoreContent("t1", "Otro cuerpo.") shouldBe false
        repository.content("t1") shouldBe "Texto limpio."
    }

    @Test
    fun noReponeNadaDeUnTextoQueNoExiste() = runTest {
        repository.restoreContent("no-existe", "Texto.") shouldBe false
        File(dir, "texts/no-existe.txt").exists() shouldBe false
    }

    @Test
    fun guardaLaFilaYElFicheroYLosDevuelveIguales() = runTest {
        repository.save(record, "Texto limpio.\n\nSegundo párrafo.")
        File(dir, "texts/t1.txt").readText() shouldBe "Texto limpio.\n\nSegundo párrafo."
        repository.get("t1") shouldBe record
        repository.findByHash("hash") shouldBe record
        repository.content("t1") shouldBe "Texto limpio.\n\nSegundo párrafo."
        repository.observeAll().first().map { it.id } shouldBe listOf("t1")
        repository.observe("t1").first() shouldBe record
        repository.markOpened("t1", Instant.ofEpochMilli(9_000))
        repository.get("t1")!!.lastOpenedAt shouldBe Instant.ofEpochMilli(9_000)
        // sin notas ni bibliografía no hay fichero de notas ni de bibliografía
        File(dir, "texts/t1.notes.txt").exists().shouldBeFalse()
        File(dir, "texts/t1.bibliography.txt").exists().shouldBeFalse()
        repository.notes("t1").shouldBeEmpty()
        repository.bibliography("t1").shouldBeEmpty()
    }

    @Test
    fun guardaLaBibliografiaApartadaComoLasNotasYSeBorraConElTexto() = runTest {
        // docs/10 §64b: era lo único que la cadena quitaba del cuerpo sin dejarlo en ninguna parte, y
        // no se puede volver a extraer, porque el fichero original no se copia (docs/10 §28a)
        val entries = listOf(
            "García, J. (1998). La memoria de trabajo y la lectura. Madrid: Cátedra.",
            "Pérez, A. (2004). Leer deprisa: mitos y datos. Barcelona: Ariel.",
        )
        repository.save(record, CONTENT, chunks("t1", 2), listOf("1 Una nota."), entries)
        repository.bibliography("t1") shouldContainExactly entries
        File(dir, "texts/t1.bibliography.txt").readText() shouldBe entries.joinToString("\n")
        // una entrada partida en dos líneas sigue siendo una, y las vacías no se guardan
        repository.save(record("t2"), "otro", bibliography = listOf("Una entrada\npartida", "  "))
        repository.bibliography("t2") shouldContainExactly listOf("Una entrada partida")

        repository.delete("t1").shouldBeTrue()
        File(dir, "texts/t1.bibliography.txt").exists().shouldBeFalse()
        repository.bibliography("t1").shouldBeEmpty()
        repository.bibliography("t2") shouldContainExactly listOf("Una entrada partida")
    }

    @Test
    fun guardaElTextoConSusSegmentosYSusNotas() = runTest {
        val segments = chapters("t1", 2) + chunks("t1", 3)
        repository.save(record, CONTENT, segments, listOf("1 Primera nota.", "2 Segunda nota, con «comillas»."))
        repository.notes("t1") shouldContainExactly listOf("1 Primera nota.", "2 Segunda nota, con «comillas».")
        File(dir, "texts/t1.notes.txt").readText() shouldBe "1 Primera nota.\n2 Segunda nota, con «comillas»."
        repository.segments("t1", SegmentKind.CHUNK) shouldContainExactly chunks("t1", 3)
        repository.segments("t1", SegmentKind.CHAPTER) shouldContainExactly chapters("t1", 2)
        repository.segment("t1-chunk-1") shouldBe chunks("t1", 3)[1]
        repository.segment("nadie").shouldBeNull()
        // primero los capítulos, después los trozos, cada tipo en orden
        repository.observeSegments("t1").first() shouldContainExactly chapters("t1", 2) + chunks("t1", 3)
    }

    @Test
    fun unaNotaConSaltosSigueSiendoUnaYLasVaciasNoSeGuardan() = runTest {
        repository.save(record, CONTENT, notes = listOf("Una nota\npartida en dos", "  ", "Otra\r\n nota"))
        repository.notes("t1") shouldContainExactly listOf("Una nota partida en dos", "Otra nota")
    }

    @Test
    fun lasNotasVanYVuelvenIgualesUnaPorLinea() = runTest {
        // Notas al azar, con semilla (CLAUDE.md), en español y sin saltos: vuelven las mismas y en orden
        val noteArb = Arb.list(Arb.list(Arb.element(NOTE_WORDS), 1..8), 0..6)
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_919, iterations = 30), noteArb) { raw ->
            run++
            val notes = raw.map { it.joinToString(" ") }
            val id = "n$run"
            repository.save(record(id), CONTENT, notes = notes)
            repository.notes(id) shouldContainExactly notes
            File(dir, "texts/$id.notes.txt").exists() shouldBe notes.isNotEmpty()
        }
    }

    @Test
    fun unHashRepetidoNoDejaFicherosHuerfanos() = runTest {
        repository.save(record, "uno")
        shouldThrowAny {
            repository.save(
                record("t2").copy(contentHash = record.contentHash),
                "dos",
                chunks("t2", 2),
                listOf("Una nota."),
                listOf("Una entrada."),
            )
        }
        File(dir, "texts/t2.txt").exists().shouldBeFalse()
        File(dir, "texts/t2.notes.txt").exists().shouldBeFalse()
        File(dir, "texts/t2.bibliography.txt").exists().shouldBeFalse()
        repository.get("t2").shouldBeNull()
        repository.segments("t2", SegmentKind.CHUNK).shouldBeEmpty()
        // el que ya estaba no se toca
        repository.content("t1") shouldBe "uno"
    }

    @Test
    fun unSegmentoRepetidoNoDejaNiFilaNiFicheros() = runTest {
        val repeated = chunks("t1", 2) + chunks("t1", 1).map { it.copy(id = "otro") }
        shouldThrowAny { repository.save(record, CONTENT, repeated, listOf("Una nota."), listOf("Una entrada.")) }
        repository.get("t1").shouldBeNull()
        File(dir, "texts/t1.txt").exists().shouldBeFalse()
        File(dir, "texts/t1.notes.txt").exists().shouldBeFalse()
        File(dir, "texts/t1.bibliography.txt").exists().shouldBeFalse()
    }

    @Test
    fun noSeGuardaEncimaDeLosFicherosDeOtroTexto() = runTest {
        repository.save(record, "uno", notes = listOf("Nota de uno."), bibliography = listOf("Entrada de uno."))
        // mismo id y otro contenido: la fila no entraría, y borrar sus ficheros perdería los del primero
        shouldThrow<IllegalStateException> { repository.save(record.copy(contentHash = "otro"), "dos") }
        repository.content("t1") shouldBe "uno"
        repository.notes("t1") shouldContainExactly listOf("Nota de uno.")
        repository.bibliography("t1") shouldContainExactly listOf("Entrada de uno.")
    }

    @Test
    fun losSegmentosTienenQueSerDelTexto() = runTest {
        shouldThrow<IllegalArgumentException> { repository.save(record, CONTENT, chunks("t2", 1)) }
        File(dir, "texts/t1.txt").exists().shouldBeFalse()
        repository.save(record, CONTENT, chunks("t1", 1))
        shouldThrow<IllegalArgumentException> { repository.replaceSegments("t1", chunks("t2", 1)) }
    }

    @Test
    fun seCuentanLosTrozosDeCadaTexto() = runTest {
        repository.observeChunkCounts().first() shouldBe emptyMap()
        repository.save(record, CONTENT, chapters("t1", 2) + chunks("t1", 3))
        repository.save(record("t2"), "otro", chunks("t2", 1))
        // uno sin trozos, de la fase 1, no está: tiene 0
        repository.save(record("t3"), "tercero")
        repository.observeChunkCounts().first() shouldBe mapOf("t1" to 3, "t2" to 1)
        repository.replaceSegments("t2", chunks("t2", 4)).shouldBeTrue()
        repository.observeChunkCounts().first() shouldBe mapOf("t1" to 3, "t2" to 4)
    }

    @Test
    fun seVuelveATrocearSoloSiNingunaSesionLeyoUnTrozo() = runTest {
        repository.save(record, CONTENT, chunks("t1", 3))
        repository.replaceSegments("t1", chunks("t1", 2)).shouldBeTrue()
        repository.segments("t1", SegmentKind.CHUNK) shouldContainExactly chunks("t1", 2)
        db.sessionDao().insert(session("s1", textId = "t1", segmentId = "t1-chunk-0"))
        repository.replaceSegments("t1", chunks("t1", 5)).shouldBeFalse()
        repository.segments("t1", SegmentKind.CHUNK) shouldContainExactly chunks("t1", 2)
    }

    @Test
    fun unTextoQuitadoLlegaConSuFechaYFueraDeLaBiblioteca() = runTest {
        repository.save(record, "uno")
        repository.markRemoved("t1", Instant.ofEpochMilli(7_000))
        repository.get("t1") shouldBe record.copy(removedAt = Instant.ofEpochMilli(7_000))
        repository.findByHash("hash")!!.removedAt shouldBe Instant.ofEpochMilli(7_000)
        repository.observe("t1").first()!!.removedAt shouldBe Instant.ofEpochMilli(7_000)
        repository.observeAll().first().shouldBeEmpty()
        // y vuelve con su contenido
        repository.restore("t1")
        repository.get("t1") shouldBe record
        repository.observeAll().first().map { it.id } shouldContainExactly listOf("t1")
        repository.content("t1") shouldBe "uno"
    }

    @Test
    fun unTextoConSesionesNoSeBorraNiPierdeSusFicheros() = runTest {
        repository.save(record, CONTENT, chunks("t1", 2), listOf("Una nota."))
        db.sessionDao().insert(session("s1", textId = "t1", segmentId = "t1-chunk-0"))
        repository.delete("t1").shouldBeFalse()
        repository.get("t1") shouldBe record
        repository.content("t1") shouldBe CONTENT
        repository.notes("t1") shouldContainExactly listOf("Una nota.")
        repository.segments("t1", SegmentKind.CHUNK) shouldContainExactly chunks("t1", 2)
        // lo que se puede hacer con él es quitarlo de la biblioteca: la sesión sigue sabiendo qué leyó
        repository.markRemoved("t1", Instant.ofEpochMilli(7_000))
        repository.observeAll().first().shouldBeEmpty()
        repository.segment("t1-chunk-0") shouldBe chunks("t1", 2)[0]
        repository.content("t1") shouldBe CONTENT
    }

    @Test
    fun unTextoSinSesionesSeBorraEnteroConSusFicheros() = runTest {
        repository.save(record, CONTENT, chapters("t1", 1) + chunks("t1", 2), listOf("Una nota."))
        repository.save(record("t2"), "otro", chunks("t2", 1), listOf("Nota del otro."))
        // una sesión de otro texto no lo impide
        db.sessionDao().insert(session("s1", textId = "t2", segmentId = "t2-chunk-0"))
        repository.delete("t1").shouldBeTrue()
        repository.get("t1").shouldBeNull()
        repository.observeSegments("t1").first().shouldBeEmpty()
        File(dir, "texts/t1.txt").exists().shouldBeFalse()
        File(dir, "texts/t1.notes.txt").exists().shouldBeFalse()
        repository.notes("t1").shouldBeEmpty()
        // el otro sigue entero
        repository.content("t2") shouldBe "otro"
        repository.notes("t2") shouldContainExactly listOf("Nota del otro.")
        // uno que no existe no se borra
        repository.delete("t1").shouldBeFalse()
    }

    @Test
    fun unTextoCuradoNoSeQuitaNiSeBorra() = runTest {
        val curated = record.copy(isCurated = true, source = TextSource.CURATED, genreAssignedBy = AssignedBy.CURATED)
        repository.save(curated, CONTENT)
        repository.markRemoved("t1", Instant.ofEpochMilli(7_000))
        repository.get("t1")!!.removedAt.shouldBeNull()
        repository.delete("t1").shouldBeFalse()
        repository.content("t1") shouldBe CONTENT
    }

    @Test
    fun unGeneroPuestoAManoPasaAUser() = runTest {
        repository.save(record.copy(genreAssignedBy = AssignedBy.HEURISTIC), CONTENT)
        repository.setGenre("t1", TextGenre.ENSAYO)
        repository.get("t1")!!.genre shouldBe TextGenre.ENSAYO
        repository.get("t1")!!.genreAssignedBy shouldBe AssignedBy.USER
        // también si elige el mismo que proponía la heurística (docs/10 §71b)
        repository.save(record("t2").copy(genreAssignedBy = AssignedBy.HEURISTIC), "otro")
        repository.setGenre("t2", TextGenre.DIVULGACION)
        repository.get("t2")!!.genreAssignedBy shouldBe AssignedBy.USER
    }

    @Test
    fun laFechaDeBorradoVaYVuelveEntreRegistroYFila() {
        val removed = record.copy(removedAt = Instant.ofEpochMilli(7_000))
        removed.toEntity().removedAt shouldBe Instant.ofEpochMilli(7_000)
        removed.toEntity().toRecord() shouldBe removed
        record.toEntity().toRecord() shouldBe record
        chunks("t1", 2).forEach { it.toEntity().toRecord() shouldBe it }
    }

    // --- v11: el mapa de páginas (fase 9) ---

    /**
     * El mapa de páginas sale igual que entró por todas las lecturas del repositorio y por los dos
     * traductores, en sus tres estados (`TextRecord.pageMap`): null en un texto sin páginas, `"UNKNOWN"` en
     * un PDF anterior a la v11 y `"pm1:…"` en uno de la v11, también vacío (ninguna ancla encontrada). El
     * repositorio no lo interpreta; lo que vale lo dice `PageMap.decode`.
     */
    @Test
    fun elMapaDePaginasVaYVuelveIgualEnSusTresEstados() = runTest {
        val step = Arb.bind(Arb.int(1..30), Arb.int(1..900)) { pages, words -> pages to words }
        val pageMapArb = Arb.bind(
            Arb.element(PageMapState.entries),
            Arb.int(0..4),
            Arb.list(step, 1..12),
        ) { state, firstPage, steps ->
            when (state) {
                PageMapState.NO_PAGES -> null
                PageMapState.BEFORE_V11 -> ImportProvenance.UNKNOWN
                PageMapState.NO_ANCHOR -> "pm1:"
                PageMapState.MAPPED -> encodedPageMap(firstPage, steps)
            }
        }
        var run = 0
        checkAll(PropTestConfig(seed = 20_260_930, iterations = 30), pageMapArb) { pageMap ->
            run++
            val id = "p$run"
            val text = record(id).copy(
                source = if (pageMap == null) TextSource.PASTED else TextSource.PDF,
                pageMap = pageMap,
            )
            text.toEntity().pageMap shouldBe pageMap
            text.toEntity().toRecord() shouldBe text

            repository.save(text, CONTENT, chunks(id, 2))
            db.textDao().get(id)!!.pageMap shouldBe pageMap
            repository.get(id) shouldBe text
            repository.findByHash(text.contentHash) shouldBe text
            repository.observe(id).first() shouldBe text
            repository.observeAll().first().single { it.id == id } shouldBe text
        }
    }

    /**
     * Las escrituras de una sola columna —abrirlo, cambiarle el género, quitarlo y devolverlo— no tocan
     * el mapa de páginas; y un texto pegado sigue sin él: null es «no tiene páginas», no un mapa perdido.
     */
    @Test
    fun elMapaDePaginasNoSePierdeAlTocarOtrasColumnasYUnPegadoSigueSinEl() = runTest {
        // falta la página de índice 2: su ancla no apareció, y sus palabras se atribuyen a la anterior
        val mapped = record.copy(source = TextSource.PDF, pageMap = "pm1:0,0;1,212;3,540")
        repository.save(mapped, CONTENT, chunks("t1", 2))
        repository.markOpened("t1", Instant.ofEpochMilli(9_000))
        repository.setGenre("t1", TextGenre.ENSAYO)
        repository.markRemoved("t1", Instant.ofEpochMilli(9_500))
        repository.restore("t1")
        repository.get("t1")!!.pageMap shouldBe "pm1:0,0;1,212;3,540"

        repository.save(record("t2"), "otro")
        db.textDao().get("t2")!!.pageMap.shouldBeNull()
        repository.get("t2")!!.pageMap.shouldBeNull()
        repository.observeAll().first().single { it.id == "t2" }.pageMap.shouldBeNull()
    }

    // --- v12: la serie (fase 11, G592) ---

    /**
     * La serie y su número salen igual que entraron por los dos traductores y por la base, con y sin número
     * y sin serie. Las dos columnas tienen valor por defecto en la fila y en el registro, así que olvidarlas
     * en un traductor compila y las deja a null: sin este test, una serie se perdería en silencio.
     */
    @Test
    fun laSerieVaYVuelveIgualPorLosDosTraductoresYPorLaBase() = runTest {
        val seriesArb = Arb.bind(Arb.element(SERIES).orNull(0.3), Arb.element(SERIES_INDICES).orNull(0.3)) { name, n ->
            name to n
        }
        var run = 0
        checkAll(PropTestConfig(seed = 20_261_016, iterations = 30), seriesArb) { (series, seriesIndex) ->
            run++
            val id = "s$run"
            val text = record(id).copy(series = series, seriesIndex = seriesIndex)
            text.toEntity().series shouldBe series
            text.toEntity().seriesIndex shouldBe seriesIndex
            text.toEntity().toRecord() shouldBe text

            repository.save(text, CONTENT, chunks(id, 2))
            db.textDao().get(id)!!.series shouldBe series
            db.textDao().get(id)!!.seriesIndex shouldBe seriesIndex
            repository.get(id) shouldBe text
            repository.findByHash(text.contentHash) shouldBe text
            repository.observe(id).first() shouldBe text
            repository.observeAll().first().single { it.id == id } shouldBe text
        }
    }

    /** Las escrituras de una sola columna no tocan la serie; y un texto sin ella la tiene a null, que es el hecho. */
    @Test
    fun laSerieNoSePierdeAlTocarOtrasColumnasYSinSerieEsNull() = runTest {
        repository.save(record.copy(series = "Episodios nacionales", seriesIndex = 2.5), CONTENT, chunks("t1", 2))
        repository.markOpened("t1", Instant.ofEpochMilli(9_000))
        repository.setGenre("t1", TextGenre.ENSAYO)
        repository.markRemoved("t1", Instant.ofEpochMilli(9_500))
        repository.restore("t1")
        repository.get("t1")!!.series shouldBe "Episodios nacionales"
        repository.get("t1")!!.seriesIndex shouldBe 2.5

        repository.save(record("t2"), "otro")
        db.textDao().get("t2")!!.series.shouldBeNull()
        db.textDao().get("t2")!!.seriesIndex.shouldBeNull()
    }

    /**
     * Un número de serie que no es finito —el infinito que da leer un `1e999` de unos metadatos, o NaN— no
     * llega a la base ni sale de ella: los dos traductores lo dejan en null, y un texto así se vuelca con el
     * mismo JSON que la copia diaria (`FullJson`: sin números no finitos), que si no fallaría entera (A17).
     * Los finitos, también los extremos, pasan tal cual.
     */
    @Test
    fun unNumeroDeSerieNoFinitoQuedaEnNullYElTextoSeVuelca() = runTest {
        val dump = Json {
            encodeDefaults = true
            prettyPrint = true
        }
        NON_FINITE_INDICES.forEachIndexed { i, index ->
            val id = "nf$i"
            val text = record(id).copy(series = "Episodios nacionales", seriesIndex = index)
            text.toEntity().seriesIndex.shouldBeNull()
            text.toEntity().copy(seriesIndex = index).toRecord().seriesIndex.shouldBeNull()

            repository.save(text, CONTENT, chunks(id, 1))
            db.textDao().get(id)!!.seriesIndex.shouldBeNull()
            val saved = repository.get(id).shouldNotBeNull()
            saved.series shouldBe "Episodios nacionales"
            saved.seriesIndex.shouldBeNull()
            dump.encodeToString(serializer<TextRecord>(), saved).shouldContain("\"seriesIndex\": null")
        }

        // una fila que ya tuviera el infinito, escrita sin pasar por el traductor: sale como null y se vuelca
        val raw = record("raw").toEntity().copy(seriesIndex = Double.POSITIVE_INFINITY)
        db.textDao().insertWithSegments(raw, chunks("raw", 1).map { it.toEntity() })
        val fromRow = repository.get("raw").shouldNotBeNull()
        fromRow.seriesIndex.shouldBeNull()
        dump.encodeToString(serializer<TextRecord>(), fromRow)

        listOf(Double.MAX_VALUE, -0.0, 1e-300).forEach { finite ->
            record("f").copy(seriesIndex = finite).toEntity().seriesIndex shouldBe finite
            record("f").toEntity().copy(seriesIndex = finite).toRecord().seriesIndex shouldBe finite
        }
    }

    // --- v12: los estilos y la portada se van con el texto (G591, G593) ---

    @Test
    fun borrarUnTextoSeLlevaSusEstilosYSuPortadaYNoLosDeOtro() = runTest {
        val assets = assets()
        repository.save(record, CONTENT, chunks("t1", 1))
        repository.save(record("t2"), "otro", chunks("t2", 1))
        assets.saveStyles("t1", STYLES)
        assets.saveCover("hash", COVER)
        assets.saveStyles("t2", STYLES)
        assets.saveCover("hash-t2", OTHER_COVER)

        repository.delete("t1").shouldBeTrue()
        File(dir, "texts/t1.styles").exists().shouldBeFalse()
        File(dir, "covers/hash.jpg").exists().shouldBeFalse()
        assets.stylesOf("t1").shouldBeNull()
        assets.coverPath("hash").shouldBeNull()
        // los del otro siguen, cada uno en su sitio
        assets.stylesOf("t2") shouldBe STYLES
        File(assets.coverPath("hash-t2").shouldNotBeNull()).readBytes() shouldBe OTHER_COVER
    }

    @Test
    fun unTextoConSesionesQueNoSeBorraConservaSusEstilosYSuPortada() = runTest {
        val assets = assets()
        repository.save(record, CONTENT, chunks("t1", 2))
        assets.saveStyles("t1", STYLES)
        assets.saveCover("hash", COVER)
        db.sessionDao().insert(session("s1", textId = "t1", segmentId = "t1-chunk-0"))

        repository.delete("t1").shouldBeFalse()
        assets.stylesOf("t1") shouldBe STYLES
        assets.coverPath("hash").shouldNotBeNull()
    }

    /** Los estilos y la portada sobre el mismo `dir`, con los temporales fuera de él, como en la app. */
    private fun assets() = FileTextAssetRepository(
        filesDir = dir,
        temporaryDir = File(dir.parentFile, "repo-test-no-backup"),
        dao = db.textDao(),
        io = UnconfinedTestDispatcher(),
    )

    /** Un mapa como el de `PageMap.encode`, «pm1:página,palabra;…», con las dos columnas estrictamente crecientes. */
    private fun encodedPageMap(
        firstPage: Int,
        steps: List<Pair<Int, Int>>,
    ): String {
        var page = firstPage
        var word = 0
        val entries = steps.map { (pageStep, wordStep) ->
            val entry = "$page,$word"
            page += pageStep
            word += wordStep
            entry
        }
        return "pm1:" + entries.joinToString(";")
    }

    /** Los estados de `TextRecord.pageMap` que genera [elMapaDePaginasVaYVuelveIgualEnSusTresEstados]. */
    private enum class PageMapState { NO_PAGES, BEFORE_V11, NO_ANCHOR, MAPPED }

    private val record = TextRecord(
        id = "t1", title = "Prueba", author = null, source = TextSource.PASTED, originalUri = null,
        contentPath = "texts/t1.txt", contentHash = "hash", language = "es", genre = TextGenre.DIVULGACION,
        genreAssignedBy = AssignedBy.USER, wordCount = 4, charCount = 25, syllableCount = 9, sentenceCount = 2,
        paragraphCount = 2, inflesz = 80.0, fernandezHuerta = 85.0, meanWordLength = 6.25, meanSentenceLength = 2.0,
        rareWordRatio = null, lexiconId = "NONE", difficultyScore = 0.2, ocrUsed = false, extractionQuality = 1.0,
        importedAt = Instant.ofEpochMilli(500), lastOpenedAt = null, isCurated = false,
        // la procedencia, con valores distintos de los predeterminados: así el viaje de ida y vuelta
        // entre registro y fila comprueba de verdad que no se queda ninguno por el camino
        // aplicadas, 415: las 412 de la regla 1 y las 3 dudosas que el usuario confirmó
        cleanersDisabled = "columns,page-numbers", hyphenJoinsApplied = 415, hyphenJoinsConfirmed = 3,
        hyphenJoinsRejected = 1,
        manuallyEdited = true, pipelineVersion = ImportProvenance.PIPELINE_VERSION, sourcePages = "12-18, 25",
        sourcePageCount = 240, qualityFormulaId = ImportProvenance.QUALITY_FORMULA,
        difficultyFormulaId = ImportProvenance.DIFFICULTY_FORMULA, genreSuggested = TextGenre.ENSAYO,
    )

    /** Otro texto como [record], con su id, su fichero y su hash. */
    private fun record(id: String) = record.copy(id = id, contentPath = "texts/$id.txt", contentHash = "hash-$id")

    private fun segment(
        textId: String,
        kind: SegmentKind,
        orderIndex: Int,
    ) = TextSegmentRecord(
        id = "$textId-${kind.name.lowercase()}-$orderIndex",
        textId = textId,
        kind = kind,
        label = if (kind == SegmentKind.CHAPTER) "Capítulo ${orderIndex + 1}" else "Capítulo 1",
        orderIndex = orderIndex,
        charStart = orderIndex * 20,
        charEnd = (orderIndex + 1) * 20,
        contentHash = "segment-hash-$textId-$kind-$orderIndex",
        wordCount = 450 + orderIndex,
        charCount = 2_000 + orderIndex,
        syllableCount = 900 + orderIndex,
        difficultyScore = 0.4,
        genreOverride = if (orderIndex == 1) TextGenre.ENSAYO else null,
        hasQuestionSet = false,
    )

    private fun chunks(
        textId: String,
        n: Int,
    ) = (0 until n).map { segment(textId, SegmentKind.CHUNK, it) }

    private fun chapters(
        textId: String,
        n: Int,
    ) = (0 until n).map { segment(textId, SegmentKind.CHAPTER, it) }

    private fun session(
        id: String,
        textId: String,
        segmentId: String?,
    ) = SessionEntity(
        id = id, profileId = "local", startedAt = Instant.ofEpochMilli(1_000), endedAt = null,
        mode = ReadingMode.RSVP, textId = textId, segmentId = segmentId, levelId = null,
        plannedBy = SessionOrigin.FREE, role = "STANDARD", planKind = SessionPlanKind.READING,
        experimentRunId = null, experimentArm = null,
        textGenre = TextGenre.DIVULGACION, textDifficultyScore = 0.4, difficultyFormulaId = "DIFFICULTY_1",
        wordsPresented = 0, charsPresented = 0,
        syllablesPresented = 0, activeMillis = 0, nominalWpm = 300, nominalMillis = 0, achievedWpm = 0.0,
        comprehension = null, comprehensionCorrected = null, effectiveWpm = null, scoreFormulaId = "NONE",
        retentionImmediate = null, backtrackCount = 0, pauseCount = 0, speedAdjustCount = 0, completed = false,
        timingValid = true, extractionQualityLow = false, powerSaveActive = false, excludedFromAnalysis = false,
        timingJitterP95Nanos = 0, displayRefreshHz = 60f, deviceModel = "test", appVersionCode = 1,
        config = SessionConfigSnapshot.of(UserPreferences(), "NONE", null),
    )

    private companion object {
        const val CONTENT = "Primer párrafo del libro.\nSegundo párrafo, más largo.\nTercero y último."

        /** Unos estilos sobre [CONTENT]: la cursiva de «párrafo» y un título. */
        val STYLES = TextStyles(
            spans = listOf(StyleSpan(StyleKind.ITALIC, 7, 14)),
            headings = listOf(StyledHeading("Capítulo 1", level = 1, bodyOffset = 0)),
        )

        /** Series como las de los metadatos de un EPUB: con tildes, ñ, comillas latinas y raya. */
        val SERIES = listOf(
            "Episodios nacionales",
            "Crónicas de la Ñ",
            "«El cementerio de los libros olvidados»",
            "Trilogía —primera serie—",
            "¿Quién mató a…?",
        )

        /** Con decimales, porque los metadatos los admiten: el 2,5 va entre el 2 y el 3. */
        val SERIES_INDICES = listOf(0.0, 1.0, 2.0, 2.5, 12.0)

        /** Lo que da `toDoubleOrNull()` con «1e999», «Infinity», «-Infinity» o «NaN» en los metadatos. */
        val NON_FINITE_INDICES = listOf("1e999".toDouble(), Double.NEGATIVE_INFINITY, Double.NaN)

        /** Una portada con la forma de un JPEG entero (SOI al principio, EOI al final), que es lo que se guarda. */
        val COVER = bytes(0xFF, 0xD8, 0xFF, 1, 2, 3, 0xFF, 0xD9)

        /** Otra, distinta de [COVER]. */
        val OTHER_COVER = bytes(0xFF, 0xD8, 0xFF, 4, 5, 6, 0xFF, 0xD9)

        fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

        /** Palabras de nota al pie: tildes, ñ, comillas latinas, cifras con coma decimal y signos de apertura. */
        val NOTE_WORDS = listOf(
            "1", "Véase", "España,", "año", "«ibídem»", "pág.", "3,14", "¿cómo?", "¡también!", "—dijo—",
            "Cervantes", "cap.", "vol.", "pingüino", "ñandú", "pp. 12-18", "op.", "cit.",
        )
    }
}
