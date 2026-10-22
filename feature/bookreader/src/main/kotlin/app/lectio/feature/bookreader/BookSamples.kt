package app.lectio.feature.bookreader

import app.lectio.core.model.StyleKind
import app.lectio.core.model.StyleSpan
import app.lectio.core.model.StyledHeading
import app.lectio.core.model.TextStyles
import app.lectio.core.ui.cover.CoverUi
import app.lectio.engine.tokenizer.Tokenizer
import app.lectio.feature.bookreader.page.BookLayoutInput
import app.lectio.feature.bookreader.page.ChapterRange
import app.lectio.feature.bookreader.page.ChunkRange

/**
 * Los libros de ejemplo del lector cómodo, en un sitio, como `LibrarySamples` en la biblioteca: los usan las
 * previsualizaciones, las capturas de la página rica y los tests que necesitan un libro de verdad en lugar de
 * prosa sorteada. Cada uno es un [BookLayoutInput] entero —cuerpo, estilos, capítulos y trozos— con los offsets
 * que le daría la ingesta: párrafos separados por un solo `\n` y sin blancos en los extremos; los títulos fuera
 * del cuerpo, en los estilos, al principio del párrafo al que dan nombre (docs/10 §65b); los capítulos seguidos
 * desde 0 hasta el final, con el salto que separa dos capítulos al final del primero, como en `SegmentPlanner`;
 * y los trozos cubriendo cada capítulo sin cruzarlo, con las palabras que cuenta el tokenizador. Lo comprueba
 * `BookSamplesTest`.
 *
 * **Todo el texto es de dominio público**: obras publicadas hace más de un siglo, de autores muertos hace más
 * de ochenta años —Cervantes en 1616, Garcilaso en 1536, Bécquer en 1870, Galdós en 1920—. Son fragmentos, con
 * cortes, en la ortografía y la puntuación de las ediciones modernizadas; lo que pone la muestra y no el
 * original (una negrita, un epígrafe, un cambio de escena) lo dice cada una.
 *
 * Todo es fijo: nada se sortea ni depende del día (CLAUDE.md), y cada llamada devuelve el mismo libro.
 */
internal object BookSamples {
    /** El idioma de las tres: parte las palabras con guion (G604). */
    const val LANGUAGE: String = "es"

    /** El título de [quijote], como lo guardaría la importación de su EPUB: el de la cabecera del índice (G671). */
    const val QUIJOTE_TITLE: String = "El ingenioso hidalgo don Quijote de la Mancha"

    /** El autor de [quijote], entero, como lo guardaría la importación. */
    const val QUIJOTE_AUTHOR: String = "Miguel de Cervantes"

    /**
     * Cervantes, «El ingenioso hidalgo don Quijote de la Mancha» (1605): seis párrafos del capítulo I y cuatro
     * del II. Dos capítulos y tres trozos, dos en el primero y uno en el segundo. Lo que ejercita:
     *
     * - el título con su subtítulo: dos títulos en el arranque de cada capítulo, de nivel 1 y 2, que la página
     *   rica pinta como título y subtítulo en cursiva; la etiqueta del capítulo es el de nivel 1, como la pone
     *   `SegmentPlanner`;
     * - la negrita de las primeras palabras de cada capítulo, y la cursiva del latín («tantum pellis et ossa
     *   fuit») y de los dos nombres que se citan como nombres («Rocinante», «don Quijote»);
     * - un párrafo de más de doscientas palabras, el segundo, que no se maqueta sin partir palabras;
     * - una cita en bloque en el capítulo II, detrás de párrafos normales: una cita, no un epígrafe.
     *
     * Pone la muestra: la negrita de arranque (una convención tipográfica, no del original), las cursivas y la
     * cita en bloque, que en el original va entre comillas dentro del párrafo de su narrador.
     */
    fun quijote(): BookLayoutInput = SampleBook(QUIJOTE).build()

    /**
     * La portada de [quijote] en el índice (G671): la **generada**, sin ruta, con el autor corto en el pie
     * («M. de Cervantes»), con la regla del libro abierto ([readerCoverOf]). Las capturas no usan portadas reales:
     * se descodifican fuera del hilo principal y podrían llegar antes o después de la captura.
     */
    fun quijoteCover(): CoverUi = readerCoverOf(QUIJOTE_TITLE, QUIJOTE_AUTHOR, imagePath = null)

    /**
     * Bécquer, «Los ojos verdes» (1861): la introducción y el principio de la parte I. Un capítulo y dos trozos;
     * el segundo empieza en el cambio de escena. Lo que ejercita:
     *
     * - un epígrafe justo detrás del título: tres versos de la Égloga I de Garcilaso de la Vega y su firma, cuatro
     *   párrafos de una misma cita;
     * - un título de dentro del capítulo («I», de nivel 2), que no abre capítulo;
     * - la raya de diálogo y los puntos suspensivos;
     * - un cambio de escena, que es un hueco entre dos párrafos y no tiene texto.
     *
     * Pone la muestra: el epígrafe, que la leyenda no trae, y el cambio de escena.
     */
    fun becquer(): BookLayoutInput = SampleBook(BECQUER).build()

    /**
     * Galdós, «Marianela» (1878): el principio del capítulo I, «Perdido», tal como llegaría **pegado**: sin
     * estilos ([TextStyles.EMPTY]) y sin capítulos, que es un solo capítulo `[0, longitud)` sin segmento ni
     * título. Dos trozos.
     */
    fun marianela(): BookLayoutInput = SampleBook(MARIANELA).build()

    /** Las tres, en el orden de arriba. */
    fun all(): List<BookLayoutInput> = listOf(quijote(), becquer(), marianela())
}

/** Un título del arranque de un capítulo de una muestra. */
private class SampleTitle(
    val text: String,
    val level: Int,
)

/**
 * Un capítulo de una muestra antes de saber dónde cae en el cuerpo: sus títulos de arranque, en orden —el
 * primero es su etiqueta— y sus bloques. [segmentId] null es el de un texto sin capítulos, sin títulos.
 */
private class SampleChapter(
    val segmentId: String?,
    val titles: List<SampleTitle>,
    val blocks: List<SampleBlock>,
)

/** Lo que va en un capítulo de una muestra, en el orden del cuerpo: un párrafo o una marca. */
private sealed interface SampleBlock

/**
 * Un párrafo, escrito en varias líneas del código que se unen con un espacio. [italic] y [bold] son trozos
 * suyos, que se buscan en él (la primera vez que aparecen); con [quote] es parte de una cita en bloque, que se
 * une con las citas que la siguen sin nada en medio.
 */
private class Para(
    raw: String,
    val italic: List<String> = emptyList(),
    val bold: List<String> = emptyList(),
    val quote: Boolean = false,
) : SampleBlock {
    val text: String = raw.trimIndent().replace('\n', ' ')
}

/** Lo que va delante del párrafo siguiente y no es texto del cuerpo. */
private sealed interface SampleMark : SampleBlock

/** Un título de dentro del capítulo. */
private class Inner(
    val text: String,
    val level: Int,
) : SampleMark

/** Un cambio de escena: un tramo vacío al principio del párrafo que sigue al hueco. */
private data object Scene : SampleMark

/** Un trozo nuevo, que empieza en el párrafo siguiente. */
private data object Cut : SampleMark

/** Que no hay una cita abierta. */
private const val NONE = -1

/**
 * Monta el [BookLayoutInput] de una muestra con los offsets que le daría la ingesta: cada párrafo detrás de un
 * `\n`; un capítulo desde su primer párrafo hasta el principio del siguiente, así que el salto que los separa es
 * del de antes; un trozo, igual, hasta el siguiente; y las palabras de cada trozo, las que el tokenizador
 * empieza dentro de él, que es como las cuenta `SegmentPlanner`.
 */
private class SampleBook(private val chapters: List<SampleChapter>) {
    private val body = StringBuilder()
    private val spans = ArrayList<StyleSpan>()
    private val headings = ArrayList<StyledHeading>()
    private val chapterStarts = ArrayList<Int>()
    private val chunkStarts = ArrayList<Int>()
    private val marks = ArrayList<SampleMark>()
    private var quoteStart = NONE
    private var quoteEnd = NONE

    fun build(): BookLayoutInput {
        for (chapter in chapters) {
            require(chapter.blocks.any { it is Para }) { "un capítulo sin párrafos no se guarda" }
            var opening: SampleChapter? = chapter
            for (block in chapter.blocks) {
                when (block) {
                    is Para -> {
                        paragraph(block, opening)
                        opening = null
                    }
                    is SampleMark -> marks += block
                }
            }
            // una cita no cruza un capítulo, y una marca detrás del último párrafo no tiene dónde ir
            closeQuote()
            require(marks.isEmpty()) { "marcas sin párrafo detrás: $marks" }
        }
        val text = body.toString()
        return BookLayoutInput(
            body = text,
            styles = TextStyles(spans = spans.toList(), headings = headings.toList()),
            chapters = chapterRanges(text.length),
            chunks = chunkRanges(text),
            language = BookSamples.LANGUAGE,
        )
    }

    /** El párrafo [para], que abre el capítulo [opening] si no es null. */
    private fun paragraph(
        para: Para,
        opening: SampleChapter?,
    ) {
        if (body.isNotEmpty()) body.append('\n')
        val start = body.length
        if (opening != null) {
            chapterStarts += start
            chunkStarts += start
            opening.titles.forEach { headings += StyledHeading(it.text, it.level, start) }
        }
        if (!para.quote || marks.isNotEmpty()) closeQuote()
        marks.forEach { place(it, start) }
        marks.clear()
        body.append(para.text)
        if (para.quote) {
            if (quoteStart == NONE) quoteStart = start
            quoteEnd = body.length
        }
        para.italic.forEach { spans += styled(StyleKind.ITALIC, para.text, it, start) }
        para.bold.forEach { spans += styled(StyleKind.BOLD, para.text, it, start) }
    }

    private fun place(
        mark: SampleMark,
        at: Int,
    ) {
        when (mark) {
            is Inner -> headings += StyledHeading(mark.text, mark.level, at)
            Scene -> spans += StyleSpan(StyleKind.SCENE_BREAK, at, at)
            Cut -> if (chunkStarts.lastOrNull() != at) chunkStarts += at
        }
    }

    private fun closeQuote() {
        if (quoteStart != NONE) spans += StyleSpan(StyleKind.QUOTE, quoteStart, quoteEnd)
        quoteStart = NONE
        quoteEnd = NONE
    }

    /** El tramo de [kind] sobre la primera aparición de [fragment] en el párrafo [text], que empieza en [start]. */
    private fun styled(
        kind: StyleKind,
        text: String,
        fragment: String,
        start: Int,
    ): StyleSpan {
        val at = text.indexOf(fragment)
        require(at >= 0) { "«$fragment» no está en su párrafo" }
        return StyleSpan(kind, start + at, start + at + fragment.length)
    }

    private fun chapterRanges(length: Int): List<ChapterRange> = chapters.mapIndexed { index, chapter ->
        ChapterRange(
            index = index,
            segmentId = chapter.segmentId,
            label = chapter.titles.firstOrNull()?.text.orEmpty(),
            bodyStart = chapterStarts[index],
            bodyEnd = chapterStarts.getOrNull(index + 1) ?: length,
        )
    }

    private fun chunkRanges(text: String): List<ChunkRange> {
        val wordStarts = Tokenizer().tokenize(text).filter { it.isWord }.map { it.start }
        return chunkStarts.mapIndexed { index, start ->
            val end = chunkStarts.getOrNull(index + 1) ?: text.length
            ChunkRange(bodyStart = start, words = wordStarts.count { it in start until end })
        }
    }
}

// Los textos. Cada párrafo va en un literal de varias líneas que [Para] une con espacios; ningún renglón acaba
// en blanco, para que no queden dos espacios seguidos.

private val QUIJOTE: List<SampleChapter> = listOf(
    SampleChapter(
        segmentId = "quijote-cap-1",
        titles = listOf(
            SampleTitle("Capítulo primero", 1),
            SampleTitle("Que trata de la condición y ejercicio del famoso hidalgo don Quijote de la Mancha", 2),
        ),
        blocks = listOf(
            Para(
                """
                En un lugar de la Mancha, de cuyo nombre no quiero acordarme, no ha mucho tiempo que vivía un hidalgo
                de los de lanza en astillero, adarga antigua, rocín flaco y galgo corredor. Una olla de algo más vaca
                que carnero, salpicón las más noches, duelos y quebrantos los sábados, lantejas los viernes, algún
                palomino de añadidura los domingos, consumían las tres partes de su hacienda. El resto della
                concluían sayo de velarte, calzas de velludo para las fiestas, con sus pantuflos de lo mesmo, y los
                días de entresemana se honraba con su vellorí de lo más fino. Tenía en su casa una ama que pasaba de
                los cuarenta y una sobrina que no llegaba a los veinte, y un mozo de campo y plaza que así ensillaba
                el rocín como tomaba la podadera. Frisaba la edad de nuestro hidalgo con los cincuenta años. Era de
                complexión recia, seco de carnes, enjuto de rostro, gran madrugador y amigo de la caza. Quieren decir
                que tenía el sobrenombre de Quijada, o Quesada, que en esto hay alguna diferencia en los autores que
                deste caso escriben, aunque por conjeturas verosímiles se deja entender que se llamaba Quijana. Pero
                esto importa poco a nuestro cuento: basta que en la narración dél no se salga un punto de la verdad.
                """,
                bold = listOf("En un lugar de la Mancha"),
            ),
            Para(
                """
                Es, pues, de saber que este sobredicho hidalgo, los ratos que estaba ocioso, que eran los más del
                año, se daba a leer libros de caballerías con tanta afición y gusto, que olvidó casi de todo punto el
                ejercicio de la caza y aun la administración de su hacienda; y llegó a tanto su curiosidad y desatino
                en esto, que vendió muchas hanegas de tierra de sembradura para comprar libros de caballerías en que
                leer, y, así, llevó a su casa todos cuantos pudo haber dellos; y de todos, ningunos le parecían tan
                bien como los que compuso el famoso Feliciano de Silva, porque la claridad de su prosa y aquellas
                entricadas razones suyas le parecían de perlas, y más cuando llegaba a leer aquellos requiebros y
                cartas de desafíos, donde en muchas partes hallaba escrito: «La razón de la sinrazón que a mi razón
                se hace, de tal manera mi razón enflaquece, que con razón me quejo de la vuestra fermosura». Y
                también cuando leía: «Los altos cielos que de vuestra divinidad divinamente con las estrellas os
                fortifican y os hacen merecedora del merecimiento que merece la vuestra grandeza». Con estas razones
                perdía el pobre caballero el juicio, y desvelábase por entenderlas y desentrañarles el sentido, que
                no se lo sacara ni las entendiera el mesmo Aristóteles, si resucitara para solo ello.
                """,
            ),
            Cut,
            Para(
                """
                En resolución, él se enfrascó tanto en su letura, que se le pasaban las noches leyendo de claro en
                claro, y los días de turbio en turbio; y así, del poco dormir y del mucho leer, se le secó el celebro
                de manera que vino a perder el juicio. Llenósele la fantasía de todo aquello que leía en los libros,
                así de encantamentos como de pendencias, batallas, desafíos, heridas, requiebros, amores, tormentas y
                disparates imposibles; y asentósele de tal modo en la imaginación que era verdad toda aquella máquina
                de aquellas sonadas soñadas invenciones que leía, que para él no había otra historia más cierta en el
                mundo.
                """,
            ),
            Para(
                """
                En efeto, rematado ya su juicio, vino a dar en el más estraño pensamiento que jamás dio loco en el
                mundo, y fue que le pareció convenible y necesario, así para el aumento de su honra como para el
                servicio de su república, hacerse caballero andante y irse por todo el mundo con sus armas y caballo
                a buscar las aventuras y a ejercitarse en todo aquello que él había leído que los caballeros andantes
                se ejercitaban, deshaciendo todo género de agravio y poniéndose en ocasiones y peligros donde,
                acabándolos, cobrase eterno nombre y fama.
                """,
            ),
            Para(
                """
                Fue luego a ver su rocín, y, aunque tenía más cuartos que un real y más tachas que el caballo de
                Gonela, que tantum pellis et ossa fuit, le pareció que ni el Bucéfalo de Alejandro ni Babieca el del
                Cid con él se igualaban. Cuatro días se le pasaron en imaginar qué nombre le pondría; porque, según
                se decía él a sí mesmo, no era razón que caballo de caballero tan famoso, y tan bueno él por sí,
                estuviese sin nombre conocido; y así, procuraba acomodársele de manera que declarase quién había
                sido, antes que fuese de caballero andante, y lo que era entonces; pues estaba muy puesto en razón
                que, mudando su señor estado, mudase él también el nombre, y le cobrase famoso y de estruendo, como
                convenía a la nueva orden y al nuevo ejercicio que ya profesaba. Y así, después de muchos nombres que
                formó, borró y quitó, añadió, deshizo y tornó a hacer en su memoria e imaginación, al fin le vino a
                llamar Rocinante, nombre, a su parecer, alto, sonoro y significativo de lo que había sido cuando fue
                rocín, antes de lo que ahora era, que era antes y primero de todos los rocines del mundo.
                """,
                italic = listOf("tantum pellis et ossa fuit", "Rocinante"),
            ),
            Para(
                """
                Puesto nombre, y tan a su gusto, a su caballo, quiso ponérsele a sí mismo, y en este pensamiento duró
                otros ocho días, y al cabo se vino a llamar don Quijote; de donde, como queda dicho, tomaron ocasión
                los autores desta tan verdadera historia que, sin duda, se debía de llamar Quijada, y no Quesada,
                como otros quisieron decir.
                """,
                italic = listOf("don Quijote"),
            ),
        ),
    ),
    SampleChapter(
        segmentId = "quijote-cap-2",
        titles = listOf(
            SampleTitle("Capítulo II", 1),
            SampleTitle("Que trata de la primera salida que de su tierra hizo el ingenioso don Quijote", 2),
        ),
        blocks = listOf(
            Para(
                """
                Hechas, pues, estas prevenciones, no quiso aguardar más tiempo a poner en efeto su pensamiento,
                apretándole a ello la falta que él pensaba que hacía en el mundo su tardanza, según eran los agravios
                que pensaba deshacer, tuertos que enderezar, sinrazones que emendar, abusos que mejorar y deudas que
                satisfacer. Y así, sin dar parte a persona alguna de su intención y sin que nadie le viese, una
                mañana, antes del día, que era uno de los calurosos del mes de julio, se armó de todas sus armas,
                subió sobre Rocinante, puesta su mal compuesta celada, embrazó su adarga, tomó su lanza y por la
                puerta falsa de un corral salió al campo con grandísimo contento y alborozo de ver con cuánta
                facilidad había dado principio a su buen deseo.
                """,
                bold = listOf("Hechas, pues, estas prevenciones"),
            ),
            Para(
                """
                Yendo, pues, caminando nuestro flamante aventurero, iba hablando consigo mesmo y diciendo: —¿Quién
                duda sino que en los venideros tiempos, cuando salga a luz la verdadera historia de mis famosos
                hechos, que el sabio que los escribiere no ponga, cuando llegue a contar esta mi primera salida tan
                de mañana, desta manera?:
                """,
            ),
            Para(
                """
                Apenas había el rubicundo Apolo tendido por la faz de la ancha y espaciosa tierra las doradas hebras
                de sus hermosos cabellos, y apenas los pequeños y pintados pajarillos con sus arpadas lenguas habían
                saludado con dulce y meliflua armonía la venida de la rosada aurora, que, dejando la blanda cama del
                celoso marido, por las puertas y balcones del manchego horizonte a los mortales se mostraba, cuando
                el famoso caballero don Quijote de la Mancha, dejando las ociosas plumas, subió sobre su famoso
                caballo Rocinante y comenzó a caminar por el antiguo y conocido campo de Montiel.
                """,
                quote = true,
            ),
            Para("Y era la verdad que por él caminaba."),
        ),
    ),
)

private val BECQUER: List<SampleChapter> = listOf(
    SampleChapter(
        segmentId = "becquer-cap-1",
        titles = listOf(SampleTitle("Los ojos verdes", 1)),
        blocks = listOf(
            Para("Corrientes aguas, puras, cristalinas,", quote = true),
            Para("árboles que os estáis mirando en ellas,", quote = true),
            Para("verde prado de fresca sombra lleno…", quote = true),
            Para("Garcilaso de la Vega, Égloga I", quote = true),
            Para(
                """
                Hace mucho tiempo que tenía ganas de escribir cualquier cosa con este título. Hoy, que se me ha
                presentado ocasión, lo he puesto con letras grandes en la primera cuartilla de papel, y luego he
                dejado a capricho volar la pluma.
                """,
            ),
            Para(
                """
                Creo que he visto unos ojos como los que he pintado en esta leyenda. No sé si en sueños, pero yo los
                he visto. De seguro no los podré describir tales cuales ellos eran: luminosos, transparentes como las
                gotas de lluvia que se resbalan sobre las hojas de los árboles después de una tempestad de verano. De
                todos modos, cuento con la imaginación de mis lectores para hacerme comprender en este que pudiéramos
                llamar boceto de un cuadro que pintaré algún día.
                """,
            ),
            Inner("I", 2),
            Para(
                """
                —Herido va el ciervo…, herido va; no hay duda. Se ve el rastro de la sangre entre las zarzas del
                monte, y al saltar uno de esos lentiscos han flaqueado sus piernas… Nuestro joven señor comienza por
                donde otros acaban… En cuarenta años de montero no he visto mejor golpe… Pero, ¡por San Saturio,
                patrón de Soria!, cortadle el paso por esas carrascas, azuzad los perros, soplad en esas trompas
                hasta echar los hígados, y hundidles a los corceles una cuarta de hierro en los ijares: ¿no veis que
                se dirige hacia la fuente de los Álamos, y si la salva antes de morir podemos darle por perdido?
                """,
            ),
            Para(
                """
                Las cuencas del Moncayo repitieron de eco en eco el bramido de las trompas, el latir de la jauría
                desencadenada, y las voces de los pajes resonaron con nueva furia, y el confuso tropel de hombres,
                perros y caballos se dirigió al punto que Íñigo, el montero mayor de los marqueses de Almenar,
                señalara como el más a propósito para cortarle el paso a la res.
                """,
            ),
            Cut,
            Scene,
            Para(
                """
                Pero todo fue inútil. Cuando el más ágil de los lebreles llegó a las carrascas jadeante y cubiertas
                las fauces de espuma, ya el ciervo, rápido como una saeta, las había salvado de un solo brinco,
                perdiéndose entre los matorrales de una trocha que conducía a la fuente.
                """,
            ),
            Para("—¡Alto!… ¡Alto todo el mundo! —gritó Íñigo entonces—. Estaba de Dios que había de marcharse."),
            Para(
                """
                Y la cabalgata se detuvo, y enmudecieron las trompas, y los lebreles dejaron refunfuñando la pista a
                la voz de los cazadores.
                """,
            ),
        ),
    ),
)

private val MARIANELA: List<SampleChapter> = listOf(
    SampleChapter(
        segmentId = null,
        titles = emptyList(),
        blocks = listOf(
            Para(
                """
                Se puso el sol. Tras el breve crepúsculo vino tranquila y oscura la noche, en cuyo negro seno
                murieron poco a poco los últimos rumores de la tierra soñolienta, y el viajero siguió adelante en su
                camino, apresurando su paso a medida que avanzaba la noche. Iba por angosta vereda, de esas que sobre
                el césped traza el constante pisar de hombres y brutos, y subía sin cansancio por un cerro en cuyas
                vertientes se alzaban pintorescos grupos de guindos, hayas y robles. (Ya se ve que estamos en el norte
                de España.)
                """,
            ),
            Para(
                """
                Era un hombre de mediana edad, de complexión recia, buena talla, ancho de espaldas, resuelto de
                ademanes, firme de andadura, basto de facciones, de mirar osado y vivo, ligero a pesar de su regular
                obesidad, y (dígase de una vez aunque sea prematuro) excelente persona por doquiera que se le mirara.
                Vestía el traje propio de los señores acomodados que viajan en verano, con el redondo sombrerete, que
                debe a su fealdad el nombre de hongo, gemelos de campo pendientes de una correa, y grueso bastón que,
                entre paso y paso, le servía para apalear las zarzas cuando extendían sus ramas llenas de afiladas
                uñas para atrapar la ropa del caminante.
                """,
            ),
            Cut,
            Para(
                """
                Detúvose, y mirando a todo el círculo del horizonte, parecía disgustado e inquieto. Sin duda no tenía
                gran confianza en la exactitud de su itinerario, y aguardaba el paso de algún aldeano que le diese
                buenos informes topográficos para llegar pronto y derechamente a su destino.
                """,
            ),
            Para(
                """
                —No puedo haberme equivocado —murmuró—. Me dijeron que atravesara el río por la pasadera… Así lo
                hice. Después, que marchara adelante, siempre adelante. En efecto, allá detrás de mí queda esa
                apreciable villa, a quien yo llamaría Villafangosa por el buen surtido de lodos que hay en sus calles
                y caminos… De modo que por aquí, adelante, siempre adelante (me gusta esta frase, y si yo tuviera
                escudo, no le pondría otra divisa), he de llegar a las famosas minas de Socartes.
                """,
            ),
        ),
    ),
)
