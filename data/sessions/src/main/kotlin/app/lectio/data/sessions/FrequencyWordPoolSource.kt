package app.lectio.data.sessions

import app.lectio.domain.WordPoolSource
import app.lectio.engine.drills.stimulus.WordPool
import app.lectio.engine.tokenizer.RankedLexicon
import app.lectio.engine.tokenizer.SpanishFrequencyList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Las palabras de los ejercicios (docs/fase-6-diseno.md §6) sobre la lista de frecuencias de P7
 * (`SpanishFrequencyList`, docs/04 §5.2): las **comunes** —las 5.000 primeras formas, las que la app no
 * llama raras—, de 3 a 8 letras, en minúsculas, en el orden de la lista. Se lee una vez por proceso y en
 * `Dispatchers.Default`: son 5.000 líneas de un recurso.
 *
 * El filtro es una conjetura 🟦: solo letras del alfabeto español (con tildes, diéresis y eñe), y sin
 * `k` ni `w`, que en una lista de subtítulos son casi siempre nombres o palabras de otra lengua
 * («jack», «walter», «okay»). Quedan nombres sin esas letras («simon», «lucy»): la lista es de lengua
 * hablada, y para medir cuánto se percibe en una exposición breve una forma frecuente sirve igual.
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
        const val ID = "${SpanishFrequencyList.LIST_ID}@${RankedLexicon.DEFAULT_RARE_ABOVE}:3-8:v1"

        const val MIN_LENGTH = 3
        const val MAX_LENGTH = 8

        private val SPANISH_LETTERS = ("abcdefghijlmnñopqrstuvxyz" + "áéíóúü").toSet()

        /** Las formas que valen para un estímulo, en su orden y sin repetir. */
        fun select(forms: List<String>): List<String> = forms
            .map { it.lowercase() }
            .filter { word -> word.length in MIN_LENGTH..MAX_LENGTH && word.all { it in SPANISH_LETTERS } }
            .distinct()
    }
}
