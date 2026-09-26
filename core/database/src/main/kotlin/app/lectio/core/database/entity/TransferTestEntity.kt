package app.lectio.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Una **prueba de transferencia** (docs/08 §4): qué prueba se hizo, sobre qué texto, y con qué se
 * equiparó ese texto. Nace en la **v10** (fase 8).
 *
 * Para qué existe, en las palabras de docs/08 §4: es «la que puede demostrar que no funciona». La
 * prueba 2 —texto convencional— es el juez del proyecto: si después de 40 sesiones la velocidad
 * efectiva en una página normal no se mueve, el entrenamiento ha mejorado el manejo de la app y nada
 * más, y la app tiene que ser capaz de decirlo. Esta tabla es lo que hace posible decirlo: sin ella
 * una prueba de transferencia es una sesión más y no se puede volver a encontrar.
 *
 * **[probe] es 1..4, no 1..6.** Las seis pruebas de docs/08 §4.1 no son seis lecturas: la 5
 * (comprensión a 10 min) y la 6 (retención a 24 h) son **ventanas de retención de estas mismas** —«dentro
 * de cada prueba», «al día siguiente»—, y cada una tiene ya su sitio, que **no es el mismo**: la de 10
 * minutos la sirve la propia sesión, como un paso con `delayBucket = MIN_10` cuyas respuestas van a
 * `answer` (docs/03 §2.4, fase 6), y solo la de 24 h es una sonda de `retention_probe`, con su cita
 * (fase 7). Guardarlas aquí también sería una segunda casa del mismo hecho, con dos curvas de olvido que
 * podrían no coincidir. Que una prueba de
 * transferencia **deje** esas dos sondas lo decide el calendario de §4.1, que no vive aquí: esta tabla no
 * lo promete y una fila suya no dice nada sobre si su retención se midió. Aquí hay **una fila por prueba
 * y por paso de lectura**: el paso es lo que identifica la lectura dentro de una sesión con plan, y por
 * eso el índice único es `(sessionId, stepIndex)` y no `(sessionId, probe)`.
 *
 * **Qué no lleva**, que es tan importante como lo que lleva:
 * - **Ninguna comprensión y ningún WPM.** El resultado de la prueba es el de su paso, en
 *   `session_step`, donde el WPM ya va al lado de su comprensión y de su velocidad efectiva
 *   (CLAUDE.md, regla 2). Copiarlos aquí sería poder enseñar un WPM de esta tabla sin la comprensión
 *   de la otra, que es exactamente lo que la regla 2 prohíbe, y además dos cifras que pueden
 *   divergir en cuanto la fórmula de la efectiva se recalcule (docs/10 §122d).
 * - **Ninguna fecha.** La fecha de la prueba es la de su sesión (`session.startedAt`), que es quien la
 *   fecha: por eso `TransferDao.latestOf` ordena con un `JOIN session` en vez de por una columna de
 *   aquí. De ahí sale también la «misma hora del día ±3 h» de docs/08 §4.2, que es una condición del
 *   momento de leer y no un dato de la prueba.
 * - **Cuántas sesiones de entrenamiento había.** Es el eje X del gráfico de docs/08 §4.3, y lo cuenta
 *   el panel sobre `session` cuando lo dibuja. Guardarlo aquí sería una segunda casa que puede
 *   contradecir el recuento real en cuanto una sesión se excluya del análisis o llegue de una copia de
 *   seguridad.
 *
 * **No es clave ajena de `session`**, como todas las tablas que apuntan a ella.
 *
 * **Qué significa que la tabla esté vacía:** «no se ha hecho ninguna prueba de transferencia», y **no**
 * «el entrenamiento no transfiere». Son lo contrario: sin filas no hay nada medido, y el gráfico de
 * §4.3 no puede dibujar ni la línea base. Quien lo pinte tiene que decir «sin medir» y no un 0 %
 * (docs/00 P1).
 */
@Entity(tableName = "transfer_test", indices = [Index(value = ["sessionId", "stepIndex"], unique = true)])
data class TransferTestEntity(
    @PrimaryKey val id: String,
    /** La sesión en la que se hizo la prueba. No es clave ajena, como el resto de tablas que apuntan a `session`. */
    val sessionId: String,
    /** El paso de lectura que es la prueba (`session_step.stepIndex`), que es donde está su resultado. */
    val stepIndex: Int,
    /**
     * Cuál de las cuatro pruebas de lectura de docs/08 §4.1 es: 1 RSVP con texto nuevo, 2 texto
     * convencional, 3 género no entrenado, 4 texto difícil. Las pruebas 5 y 6 no pasan por aquí; ver el
     * KDoc de la clase.
     *
     * Es un `Int` y no un enum porque es el número de la tabla del documento, y esa numeración es la que
     * usa el calendario de §4.1 («cada 10 sesiones», «cada 20»). La app **no dice cuál es la prueba
     * clave** (§4.2), para no provocar un esfuerzo extra en la 2: este número es un dato de análisis y
     * no una etiqueta que la pantalla de la prueba pueda enseñar.
     */
    val probe: Int,
    /** El texto que se leyó. Curado siempre, y en una variante nunca usada antes (docs/08 §4.2, docs/06 §1). */
    val textId: String,
    /** El trozo que se leyó, que es lo que se equipara: la dificultad del texto entero no dice la del trozo. */
    val segmentId: String,
    /**
     * El trozo de la prueba **anterior del mismo número** con el que se equiparó este; null cuando no
     * había ninguna, es decir en la primera prueba de ese número. Una prueba solo es comparable con las
     * de su número: comparar la 2 con la 1 sería comparar dos formatos.
     */
    val referenceSegmentId: String?,
    /**
     * La diferencia de dificultad contra [referenceSegmentId] **en el momento de la prueba**, con signo;
     * null cuando no había con qué comparar. La tolerancia de docs/08 §4.2 es ±0,05.
     *
     * Se guarda aunque parezca derivable de los dos trozos: `text_segment.difficultyScore` se puede
     * recalcular después —otra fórmula, otro léxico—, así que la diferencia **de aquel día** no se
     * podría reconstruir. Es el mismo motivo por el que la sesión congela la dificultad del texto.
     */
    val difficultyDelta: Double?,
    /**
     * La longitud de este trozo entre la de [referenceSegmentId], en palabras: 1,0 es la misma longitud
     * y la tolerancia de docs/08 §4.2 es ±10 %. Null cuando no había con qué comparar. Se guarda por lo
     * mismo que [difficultyDelta]: volver a trocear el texto cambiaría las palabras de sus trozos.
     */
    val lengthRatio: Double?,
    /**
     * Si el texto cumplió las dos tolerancias de docs/08 §4.2, **con las de aquel día**.
     *
     * **Null es a propósito y no «no se sabe»: significa «no había con qué equiparar»**, que es el caso
     * de la primera prueba de ese número. Es el mismo null que [referenceSegmentId], y los dos van
     * juntos: sin referencia no hay veredicto que dar, y un `false` ahí diría que la equiparación falló
     * cuando lo que pasa es que no tocaba.
     *
     * **Un `false` no invalida nada.** Si ningún texto del corpus cumple las tolerancias se usa el más
     * cercano y esta columna lo dice: la prueba se hizo y su resultado cuenta, pero la comparación con
     * la anterior es **más débil**, y quien la pinte tiene que decirlo. Descartar la prueba sería peor:
     * con el corpus del MVP dejaría la serie de §4.3 sin puntos, y una serie vacía no es un resultado
     * negativo, es una medida que no se hizo.
     */
    val matched: Boolean?,
)
