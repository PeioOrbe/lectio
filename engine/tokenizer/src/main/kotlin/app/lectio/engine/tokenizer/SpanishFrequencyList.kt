package app.lectio.engine.tokenizer

/**
 * La lista de frecuencias del español (P7, decidido el 19-09-2026): FrequencyWords 2018 de Hermit
 * Dave, sacada de OpenSubtitles 2018, con licencia CC BY-SA 4.0 y recortada a las 5.000 formas más
 * frecuentes. La atribución va en `NOTICE.txt`, junto al fichero, y en `THIRD_PARTY.md`.
 *
 * Una palabra es rara si queda fuera de esas 5.000 (docs/04 §5.2). En español, las frecuencias de
 * subtítulos explican más varianza de los tiempos de decisión léxica que las de textos escritos
 * (Cuetos, Glez-Nosti, Barbón y Brysbaert, 2011, SUBTLEX-ESP, Psicológica 32: 133-143); SUBTLEX-ESP
 * solo se distribuye para investigación, y esta lista es del mismo tipo. La contrapartida es la de cualquier
 * lista de lengua hablada: entre las 5.000 hay nombres propios frecuentes en el cine, y quedan
 * fuera palabras corrientes en un texto de divulgación.
 */
object SpanishFrequencyList {
    const val LIST_ID = "FREQUENCYWORDS_ES_2018"

    /**
     * Junto a esta clase en el classpath: una forma por línea, en orden de frecuencia, y su recuento.
     * Desde la fase 2, la lista de 50.000 formas tal como se publica (antes, sus 5.000 primeras
     * líneas): la entera sirve para reunir palabras cortadas a final de línea ([RankedLexicon.contains],
     * docs/05 §3.4), y las raras siguen siendo las de fuera de las 5.000, así que el id no cambia.
     */
    private const val RESOURCE = "lexicon/es-frequencywords-2018-50k.txt"

    fun load(): RankedLexicon {
        val stream = requireNotNull(SpanishFrequencyList::class.java.getResourceAsStream(RESOURCE)) {
            "falta el recurso $RESOURCE"
        }
        val ranks = HashMap<String, Int>(EXPECTED_WORDS * 2)
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines.forEachIndexed { index, line ->
                val word = line.substringBefore(' ').lowercase()
                if (word.isNotEmpty()) ranks.putIfAbsent(word, index + 1)
            }
        }
        return RankedLexicon(LIST_ID, ranks)
    }

    /** Tamaño inicial del mapa: el de la lista grande, que es la que se espera empaquetada. */
    private const val EXPECTED_WORDS = 50_000
}
