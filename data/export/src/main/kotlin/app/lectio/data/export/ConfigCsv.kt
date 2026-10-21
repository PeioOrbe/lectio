package app.lectio.data.export

import app.lectio.core.model.SessionConfigSnapshot

/**
 * Las columnas `cfg_*` de la configuración congelada que llevan `sessions.csv` y `steps.csv`
 * (docs/03 §5), al final de las dos cabeceras.
 *
 * **Por qué no basta con `mode`.** El paquete decía que cada fila lleva su modo y que con eso se
 * separan las condiciones, y no es cierto en un caso que la app sí separa por dentro: el **texto
 * continuo en dos columnas** (docs/10 §119c) se guarda con `mode = CONVENTIONAL`, igual que la
 * condición de control, y lo único que los distingue es [SessionConfigSnapshot.columnCount]
 * (`readsInColumns`, `:domain`). La app no los promedia juntos ni alimenta la curva con el segundo;
 * quien analizara este paquete en R o en Python sí lo haría, **sin enterarse**. Es la razón por la
 * que el marcapasos es un modo propio y no un ajuste (docs/10 §54d): una sesión de control que no
 * es de control tiene que poder separarse. La lectura en columnas no llegó a tener modo propio, así
 * que se separa por aquí.
 *
 * **Qué entra y qué no.** Entra un campo del snapshot si dos filas **con el mismo `mode` y el mismo
 * `nominal_wpm`** serían condiciones distintas por su culpa, y no se deduce de ninguna columna que
 * ya viaje. Con esa regla se quedan fuera:
 *
 *  - lo que el modo ya dice: el ORP encendido (modo 3 contra el 2), los grupos (modo 4), la página
 *    (modos 1 y 5) y el marcapasos (`CONVENTIONAL_PACED`, cuyo `pacerWpm` va además en
 *    `nominal_wpm`);
 *  - los parámetros de la temporización natural, que modelan la duración **dentro** de un bloque y
 *    no la condición del bloque: `cfg_timing_mode` ya dice si se aplicaron;
 *  - la apariencia —letra, tema, colores, márgenes, guía central—, que es un confusor longitudinal y
 *    no una condición, y que el diccionario manda buscar en `lectio-full.json`.
 *
 * **El desplazamiento continuo entra** (v13), aunque venga del lector cómodo y se parezca a la apariencia:
 * `cfg_continuous_scroll` no dice cómo se ve el texto sino **cómo se recorre**, como `cfg_column_count`
 * dice cómo se reparte. Dos filas `COMFORT` con el mismo `nominal_wpm` —el 0 de una lectura sin velocidad
 * pedida—, una pasando página y otra desplazando, son lecturas distintas, y nada más en el paquete lo dice.
 * Por eso va justo detrás de `cfg_column_count`: las dos son la maqueta de la página.
 *
 * La excepción son las **dos de la agrupación**, `cfg_chunk_timing_id` y su
 * `cfg_chunk_fixed_cost_millis`, que parecen parámetros y no lo son: el reparto del tiempo de un
 * bloque agrupado no se guarda en ninguna tabla **porque se recalcula desde el snapshot**
 * (docs/09 G93), y de ese recálculo sale la precondición `fit.exact` con la que el experimento D
 * decide si una lectura cuadró (docs/09 G63). Sin las dos, ese filtro no se puede repetir fuera de
 * la app, que es para lo que existe el paquete.
 *
 * Lo que queda fuera **no se pierde**: el snapshot entero viaja en `lectio-full.json`, y el `README`
 * del paquete lo dice con esas palabras. Esto son doce columnas para no tener que abrir el volcado
 * cada vez que hay que saber qué condición fue una fila.
 *
 * **Van al final de las dos cabeceras y en el mismo orden en las dos** (docs/03 §5): un script que
 * lee por posición no se entera de que han aparecido, y quien lea las dos no tiene que recordar dos
 * órdenes. En el paso 0 de una sesión de un texto son espejo de la sesión, como todo lo demás.
 */
object ConfigCsv {
    val HEADER = listOf(
        "cfg_timing_mode",
        "cfg_column_count",
        "cfg_continuous_scroll",
        "cfg_words_per_fixation",
        "cfg_fixations_per_line",
        "cfg_guide_level",
        "cfg_orp_strategy_id",
        "cfg_orp_proportion",
        "cfg_chunk_timing_id",
        "cfg_chunk_fixed_cost_millis",
        "cfg_questions_per_block",
        "cfg_option_count",
    )

    /**
     * Las celdas de [config], en el orden de [HEADER].
     *
     * `cfg_orp_proportion` queda **vacía** cuando la estrategia no es proporcional, que es lo que
     * dice [CsvRow.number] de un nulo: no hay proporción que mirar, no es una proporción de 0. Y
     * `cfg_continuous_scroll`, vacía en una fila anterior a la v13, que no lo registró: «no se sabe», que
     * no es el `0` de una lectura que pasó página.
     */
    fun cells(config: SessionConfigSnapshot): List<String> = CsvRow()
        .text(config.timingMode.name)
        .int(config.columnCount)
        .flag(config.continuousScroll)
        .int(config.wordsPerFixation)
        .int(config.fixationsPerLine)
        .int(config.guideLevel)
        .text(config.orpStrategyId)
        .number(config.orpProportion)
        .text(config.chunkTimingId)
        .int(config.chunkFixedCostMillis)
        .int(config.questionsPerBlock)
        .int(config.optionCount)
        .build()
}
