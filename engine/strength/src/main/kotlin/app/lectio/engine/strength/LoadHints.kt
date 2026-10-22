package app.lectio.engine.strength

/**
 * Lo que se propone en la pregunta de la carga además de lo leído (capa C2a): las otras cargas que el PC vio posibles
 * y la de la serie de barra anterior, para los botones de «también posible» y «como en la serie N». **Solo en
 * memoria**, como las razones ([LoadDoubt]): la fila de la duda guarda lo detectado y lo respondido, nada más. Sin
 * ellas —tras la pasada del fichero o con la sesión leída de la base—, la pregunta lleva los botones de siempre.
 *
 * @property alternativesKg `barra + 2 × Σ lado` de cada alternativa de la lectura ([LoadReading.alternatives]), de
 *   más a menos probable, sin la que ya se propone.
 * @property previousSetKg la carga sabida de la serie de barra anterior ([LoadRuns.knownLoadKg]); null si no la hay o
 *   si no se sabe.
 * @property previousSetNumber el número de esa serie en la sesión, su `orderIndex + 1`; null sin serie anterior.
 */
data class LoadHints(
    val alternativesKg: List<Double>,
    val previousSetKg: Double?,
    val previousSetNumber: Int?,
)
