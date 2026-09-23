package app.lectio.domain

import app.lectio.engine.drills.stimulus.WordPool

/**
 * Las palabras de los estímulos de los ejercicios (docs/fase-6-diseno.md §6): de la lista de frecuencias
 * (P7), filtradas y con su identificador congelado (`drill_result.wordPoolId`), que con la semilla
 * reproduce los estímulos. Lo implementa la capa de datos (`FrequencyWordPoolSource`).
 *
 * El identificador cambia con cualquier cambio de la lista o del filtro: la semilla sola no reproduce
 * nada si las palabras son otras.
 */
fun interface WordPoolSource {
    suspend fun wordPool(): WordPool
}
