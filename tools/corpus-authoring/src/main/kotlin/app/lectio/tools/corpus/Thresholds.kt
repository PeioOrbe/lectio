package app.lectio.tools.corpus

/**
 * **El único sitio del validador donde hay números.** Cada uno sale de un hallazgo concreto del
 * piloto de dos textos (`docs/corpus/borradores/validacion.md`, 20-09-2026) o de `docs/06`, y cada
 * uno lleva al lado de dónde sale. Los que se midieron llevan también **la meseta** en la que se
 * pueden mover sin cambiar el veredicto sobre el piloto; los que salen de docs/06 o de un solo caso
 * lo dicen en vez de inventarse un intervalo.
 *
 * **Aviso de calibración** (docs/01 🟦): están medidos sobre **dos** textos y 28 ítems, los dos en
 * español y de la misma mano. Las mesetas son anchas, pero eso no dice nada sobre un texto jurídico
 * o un ensayo de frases largas. Al llegar al cuarto texto hay que volver a imprimir las tablas de
 * medidas antes de dar el catálogo por fijado.
 */
data class Thresholds(
    /**
     * La puerta de docs/06 §3.3, aplicada **en los dos sentidos**: la correcta destacada por larga
     * y la correcta destacada por corta. El documento solo vigila el primero, y `validacion.md`
     * señala expresamente que el caso inverso también delata el ítem.
     *
     * Dispara en 1,83 · 1,57 · 1,48 · 1,37, todos con hallazgo.
     */
    val ratioError: Double = 1.60,
    /** El aviso, por debajo del error. Meseta: 1,36–1,47 sin cambiar qué ítems del piloto avisan. */
    val ratioWarn: Double = 1.35,
    /**
     * Suelo de la opción más larga para que la razón signifique algo. Sin él, `nar-001-B-5` daría
     * 1,54 con opciones de 12 a 20 caracteres, y ese ítem es de los que el informe humano declara
     * bien controlados en forma. Meseta: de 21 a 35.
     */
    val ratioMinLongest: Int = 25,
    /**
     * La correcta es el extremo único de longitud —la más larga o la más corta de las cuatro— y le
     * saca al menos esto a la siguiente. Dispara en 7 ítems del piloto, **los 7 en `div-001`**, y el
     * siguiente valor observado es 3. El borde es justo: a 3 entrarían tres ítems más —`div-001-A-6`,
     * `nar-001-A-4` y `nar-001-A-5`— y a ninguno de los tres lo señala por forma el informe humano,
     * que además dice de `nar-001` que la tiene bien controlada.
     */
    val extremeChars: Int = 4,
    /**
     * Cita literal máxima de la correcta dentro del texto, en caracteres, para los tipos que piden
     * deducir: `INFERENCE`, `CAUSAL` y `MAIN_IDEA`. Caza `nar-001-B-4` (50: el texto menos la raya
     * de diálogo). Meseta: 19–50.
     */
    val quoteInferred: Int = 30,
    /**
     * Lo mismo para los tipos que sí preguntan por lo explícito (`LITERAL`, `DETAIL`, `RETENTION`),
     * donde citar es legítimo hasta cierto punto. Caza `div-001-B-1` (41). Meseta: 30–41.
     */
    val quoteExplicit: Int = 40,
    /**
     * Solape de palabras de contenido entre dos respuestas correctas del mismo texto: si dos ítems
     * miden la misma cláusula, el conjunto tiene menos información de la que parece. Meseta:
     * 0,39–0,60. **Sensible a la lista de paro**, que por eso se congela con test de regresión.
     */
    val echoOverlap: Double = 0.50,
    /** Y al menos tantas raíces compartidas: con dos, `nar-001-A-7 × B-7` daría un falso positivo. */
    val echoRoots: Int = 3,
    /**
     * O un calco literal de esta longitud, **contando las palabras función**: si el enunciado de un
     * ítem más su respuesta contienen, palabra por palabra, la respuesta de otro, el segundo se
     * regala aunque las dos respuestas no se parezcan. En el piloto caza `div-001-A-1 → B-2`
     * («sostiene parte del peso del»), que es una fuga en el tipo de más peso.
     *
     * Medido: los pares no trampa dan 5, 4, 3, 3, 3… en `div-001` y 3 como máximo en `nar-001`, que
     * es el texto que el informe humano declara bien controlado. A 4 entraría `B-1 → B-4`, que ya
     * caza el solape; a 3, ruido. La meseta es estrecha y el número se queda en 5.
     */
    val echoNgram: Int = 5,
    /**
     * Jaccard de las palabras de dos enunciados de variantes distintas: la plantilla clonada. Las
     * dos trampas del piloto dan 1,00 y 0,82; el tercer par más parecido, 0,38. Meseta: 0,39–0,82.
     */
    val templateJaccard: Double = 0.60,
    /**
     * Una `RETENTION` mide lo que se leyó al principio y se recuerda al final. Si una palabra de la
     * respuesta reaparece en esta cola del texto, mide recencia. Caza `nar-001-A-6` (el caramelo, al
     * 99 %). **Sale de un hallazgo y no de una distribución**, así que no tiene meseta que enseñar:
     * es la regla más frágil de las que miden algo. Otros umbrales tampoco la tienen —los que
     * vienen de docs/06 §3.3 o de una decisión—, pero esos no pretenden salir de una medida.
     */
    val recencyTailPct: Double = 0.20,
    /** Palabras más cortas que esto no dicen nada al reaparecer. */
    val recencyMinLetters: Int = 5,
    /** docs/06 §3.3 literal. */
    val stemMinChars: Int = 15,
    /**
     * Suelo para que la respuesta encontrada dentro del enunciado no sea una casualidad.
     * **No sale de ningún hallazgo del piloto**: ninguno de sus 28 ítems tiene el enunciado
     * conteniendo su respuesta, así que no hay meseta que medir. Con la coincidencia exigida en
     * frontera de palabra, cualquier valor de 3 en adelante da el mismo veredicto; está solo para
     * que una correcta de dos letras no dispare por aparecer dentro de otra palabra.
     */
    val verbatimMinChars: Int = 4,
    /**
     * Caracteres de prefijo con los que se emparejan dos palabras: es un sucedáneo de lematización
     * con errores en los dos sentidos. Junta «láminas» con «lámina»; pierde «abre» con «abren».
     */
    val stemPrefixMatch: Int = 5,
) {
    companion object {
        /**
         * Sube cuando cambia lo que el validador encuentra. Va en la cabecera del informe: un
         * informe sin versión no se puede comparar con el de la semana pasada.
         */
        const val VALIDATOR_VERSION = "CORPUS_CHECK_1"
    }
}
