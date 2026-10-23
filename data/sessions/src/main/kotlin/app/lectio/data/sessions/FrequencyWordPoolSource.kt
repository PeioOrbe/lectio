package app.lectio.data.sessions

import app.lectio.domain.WordPoolSource
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.tokenizer.RankedLexicon
import app.lectio.engine.tokenizer.SpanishFrequencyList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Las palabras de los ejercicios (docs/04 §8.1) sobre la lista de frecuencias de P7
 * (`SpanishFrequencyList`, docs/04 §5.2): las **comunes** —las 5.000 primeras formas, las que la app no
 * llama raras—, de 3 a 8 letras, en minúsculas, en el orden de la lista. Se lee una vez por proceso y en
 * `Dispatchers.Default`: son 5.000 líneas de un recurso.
 *
 * El filtro es una conjetura 🟦: solo letras del alfabeto español (con tildes, diéresis y eñe), y sin
 * `k` ni `w`, que en una lista de subtítulos son casi siempre nombres o palabras de otra lengua
 * («jack», «walter», «okay»); y, desde la v2 (G931), solo lo que **tiene pinta de palabra española**
 * ([looksSpanish]): sin letras dobles que el español no escribe ni terminaciones que no tiene, que es lo
 * que deja fuera «jessica», «anne», «robert», «henry» o «you». Quedan los nombres que nada en sus letras
 * delata («brian», «joe», «isabel»): la lista es de lengua hablada, y para medir cuánto se percibe en una
 * exposición breve una forma frecuente sirve igual.
 *
 * [ID] se guarda con cada pasada (`drill_result.wordPoolId`) y con la semilla reproduce sus estímulos:
 * cualquier cambio de la lista, del corte o del filtro tiene que cambiarlo.
 */
class FrequencyWordPoolSource(
    private val forms: () -> List<String> = { SpanishFrequencyList.forms(RankedLexicon.DEFAULT_RARE_ABOVE) },
) : WordPoolSource {
    private val pool: WordPool by lazy { WordPool(ID, select(forms())) }

    override suspend fun wordPool(): WordPool = withContext(Dispatchers.Default) { pool }

    companion object {
        /** La lista, el corte de las comunes, las longitudes y la versión del filtro. */
        const val ID = "${SpanishFrequencyList.LIST_ID}@${RankedLexicon.DEFAULT_RARE_ABOVE}:3-8:v2"

        const val MIN_LENGTH = 3
        const val MAX_LENGTH = 8

        private val SPANISH_LETTERS = ("abcdefghijlmnñopqrstuvxyz" + "áéíóúü").toSet()

        /** Las letras dobles que el español escribe; cualquier otra («ss», «nn», «tt») es de otra lengua. */
        private val SPANISH_DOUBLES = setOf("ll", "rr", "cc", "ee", "oo")

        /** Con qué acaba una palabra española, además de la «y» tras vocal y la «u» tras consonante. */
        private const val FINAL_LETTERS = "aeioáéíóúnsrldzj"
        private const val VOWELS = "aeiouáéíóú"

        /** Las formas que valen para un estímulo, en su orden y sin repetir. */
        fun select(forms: List<String>): List<String> = forms
            .map { it.lowercase() }
            .filter { word -> word.length in MIN_LENGTH..MAX_LENGTH && word.all { it in SPANISH_LETTERS } }
            .filter(::looksSpanish)
            .distinct()

        /**
         * 🟦 Si [word] tiene pinta de palabra española (G931): sin letras dobles que el español no escribe
         * y con una terminación que el español tiene —una vocal, n, s, r, l, d, z, j; la «y» solo tras
         * vocal («rey», «estoy») y la «u» solo tras consonante («tribu», «espíritu»)—. Sin diccionario, es
         * lo más que se puede decir: «jessica», «anne», «robert», «henry» y «you» se quedan fuera; «brian»,
         * «joe» o «and» pasan.
         */
        fun looksSpanish(word: String): Boolean {
            val foreignDouble = word.zipWithNext().any { (a, b) -> a == b && "$a$b" !in SPANISH_DOUBLES }
            if (foreignDouble || word.isEmpty()) return false
            val last = word.last()
            val before = word.getOrNull(word.length - 2)
            return when (last) {
                'y' -> before != null && before in VOWELS
                'u' -> before != null && before !in VOWELS
                else -> last in FINAL_LETTERS
            }
        }
    }
}
