package app.lectio.domain

/**
 * La máquina de la sesión cómoda (fase 11; G580–G584, G621–G623 y G627): de lo que pasa en el lector cómodo
 * —aterrizar, pasar página, volver atrás, cambiar «Aa», ir a segundo plano, entrenar desde aquí, salir— a lo que hay
 * que escribir, sin escribir nada ella. Es **pura**: no tiene reloj, ni puertos, ni más estado que el [ComfortState]
 * que recibe y devuelve. El tiempo llega en cada evento, y es el **activo** del cronómetro del lector (G585). El
 * lector le pasa los eventos en el orden en que ocurren y `ComfortSitting` ejecuta los efectos, también en orden.
 *
 * **Qué está leído (G581).** Al pasar adelante desde la página `p` se mide `R = [max(ancla, p.first), p.end)`:
 * - si `R` está vacío, es una **relectura** y no pasa nada;
 * - si `p` estuvo a la vista menos de [ComfortRules.dwellNanos] de `|R|` palabras, es un **salto**: no cuenta, y
 *   cierra sin completar la sesión que hubiera abierta;
 * - si no, el paso **cuenta**: acredita el tiempo que `p` estuvo a la vista, con el tope de una visita (G621), y lo
 *   reparte entre los trozos que toca `R` **por palabras** (G622).
 *
 * El umbral se cuenta desde el ancla: tras aterrizar a mitad de página (en el marcador o al volver del RSVP) solo
 * cuentan, y solo se exigen, las palabras desde ella.
 *
 * **Una sesión por trozo, con apertura perezosa (G580).** Una sesión es un **run**: una tirada contigua de palabras
 * de un trozo. Ningún evento escribe nada hasta el primer paso que cuenta; en ese paso salen juntos el
 * [ComfortEffect.Open] y el [ComfortEffect.Save] de su primer fragmento, así que el marcador del libro queda en
 * `p.end`, la primera palabra de la página que se ve. Los pasos siguientes del mismo trozo solo mueven la frontera
 * del run y acumulan su tiempo; se guarda (G584) al cambiar de trozo, al saltar, al aterrizar en otro sitio, al ir a
 * segundo plano, al entrenar desde aquí, al cerrar «Aa» y al salir, y nunca por fotograma. Al llegar al final del
 * trozo, la sesión se cierra `completed` si empezó en su palabra 0 y `continuedToEnd` si empezó más adelante.
 *
 * **El suelo.** El ancla dice desde dónde cuenta la página a la vista; el suelo ([ComfortState.floor]), hasta dónde
 * está ya contado lo de esta visita: lo de antes se contó o quedaba antes del aterrizaje. Aterrizar los pone en el
 * mismo sitio, y cada paso que cuenta los lleva juntos a `p.end`. Un **salto** lleva el ancla a la página siguiente y
 * deja el suelo donde estaba: lo saltado no está contado, y sigue pudiéndose contar. Así el ancla es siempre
 * `max(página.first, suelo)`, el suelo nunca la pasa y, entre dos aterrizajes, ninguna palabra se acredita dos veces:
 * lo acreditado queda siempre por debajo del suelo, que solo sube.
 *
 * **Atrás.** Volver atrás no reduce lo visto: el ancla vuelve al suelo, así que las páginas que se vuelven a pasar por
 * detrás de él son relecturas, y una página que se saltó cuenta si ahora se pasa con tiempo. Sin un salto antes, el
 * ancla ya estaba en el suelo y atrás no cambia nada; tras hojear hacia delante deprisa, volver a donde se estaba sigue
 * contando desde allí, y lo hojeado no deja un hueco en el trozo. Atrás **a otro trozo** (G623) —una página cuya
 * primera palabra cae en un trozo anterior al del run abierto o, sin run, al de `ancla − 1`— cierra la sesión y vuelve
 * a aterrizar en la primera palabra de esa página: la siguiente pasada con tiempo abre otra. Ese aterrizaje solo baja
 * el suelo: si quedaba más atrás, por un salto, se queda allí, porque subirlo daría por contado lo que se hojeó antes
 * de la página que cruza los dos trozos.
 *
 * **Atrás desde una página de fin.** Mirar atrás desde «Fin del capítulo» o desde «Fin» no vuelve a contar nada: sin
 * run, atrás desde ellas es siempre relectura, y el ancla vuelve al suelo. Ahí el ancla es la palabra que sigue al
 * capítulo, o el total del libro, y la última página empieza en un trozo anterior al último siempre que este tenga
 * menos palabras que ella; con la regla de `ancla − 1`, volver a ella sería otro aterrizaje, y pasarla de nuevo
 * volvería a abrir, guardar y cerrar los trozos que cruza. Una última página que se pasó deprisa se sigue pudiendo
 * contar: el suelo se quedó en ella.
 *
 * **Lo que se pierde, a propósito.** El tiempo de la página a la vista no se acredita hasta pasarla, así que se pierde
 * al cerrar; y el de las palabras sin guardar de un run que ya no está abierto ([ComfortEvent.Lapsed]), también. La
 * visita vuelve a empezar cada vez que cambia lo que se ve —al aterrizar, al pasar página, al repaginar y al cerrar
 * «Aa» con algo cambiado—, así que el tiempo que la página ya llevaba a la vista se pierde también entonces. Lo que
 * nunca pasa es lo contrario: un fragmento con palabras que no se pasaron con tiempo, o con más tiempo del que
 * estuvieron a la vista. Una página repaginada puede tener más palabras que la de antes, y el tiempo de la de antes no
 * dice nada de ellas; y la sesión que se abra después congela la presentación nueva (regla 6, G586), que no es la que
 * se pintó mientras corría ese tiempo.
 *
 * **Una página que no sigue a la anterior.** El lector pasa siempre a la página contigua, pero la máquina no se fía:
 * si tras un cambio de página la página a la vista empieza después del ancla, las palabras de en medio no se vieron,
 * y es un salto —el run se cierra y el ancla pasa a la primera palabra de la página, sin mover el suelo—. Así el ancla
 * nunca queda antes de la página a la vista.
 */
object ComfortTracker {
    /** El id del primer run de una máquina recién empezada. Los siguientes solo crecen ([ComfortState.nextRun]). */
    const val FIRST_RUN: Long = 1L

    /**
     * La máquina al aterrizar por primera vez en [page], en el instante activo [at], con el ancla [anchor]: exacta si
     * se abre en el marcador o al volver del RSVP, `page.first` si no. El ancla se acota a la página, que es donde
     * puede estar la primera palabra que cuenta, y el suelo empieza en ella. Sin run: nada está abierto hasta el
     * primer paso que cuente.
     */
    fun start(
        anchor: Int,
        page: PageSpan,
        at: Long,
    ): ComfortState = landingAnchor(anchor, page).let { landing ->
        ComfortState(anchor = landing, page = page, shownAt = at, run = null, nextRun = FIRST_RUN, floor = landing)
    }

    /**
     * Un paso de la máquina: el estado [s] tras el evento [e], los efectos que hay que ejecutar en orden y, tras
     * [ComfortEvent.TrainFromHere], la palabra global donde empieza el RSVP. [bounds] son los trozos del libro y
     * [rules], el tiempo mínimo de una página y el tope de una visita.
     */
    fun step(
        s: ComfortState,
        e: ComfortEvent,
        bounds: ChunkBounds,
        rules: ComfortRules = ComfortRules(),
    ): ComfortStep = when (e) {
        is ComfortEvent.Landed -> landed(s, e.anchor, e.page, e.at, bounds)
        is ComfortEvent.TurnedForward -> forward(s, e, bounds, rules)
        is ComfortEvent.TurnedBackward -> backward(s, e, bounds)
        is ComfortEvent.Repaginated -> repaginated(s, e, bounds)
        // «Aa» cerrado con algo cambiado (G586): la misma ancla, y la siguiente pasada abre otra sesión en ella; la
        // visita vuelve a empezar, porque la sesión nueva no se lleva el tiempo que se leyó con la presentación vieja
        is ComfortEvent.PresentationChanged ->
            ComfortStep(s.copy(run = null, shownAt = e.at), closing(s.run, bounds))
        is ComfortEvent.Backgrounded -> backgrounded(s, bounds)
        // la sesión ya no está abierta: se olvida sin escribir, y lo que quedaba sin guardar se pierde
        is ComfortEvent.Lapsed -> ComfortStep(if (s.run?.id == e.run) s.copy(run = null) else s, emptyList())
        // G627: la página a la vista no cuenta, y el RSVP empieza en su primera palabra, también tras aterrizar en ella
        is ComfortEvent.TrainFromHere ->
            ComfortStep(s.copy(run = null), closing(s.run, bounds), trainFrom = s.page.first)
        is ComfortEvent.Exited -> ComfortStep(s.copy(run = null), closing(s.run, bounds))
    }

    /**
     * Se aterriza en [page] con [anchor]: se guarda lo que faltaba de la sesión abierta y se cierra sin completar. El
     * suelo pasa al ancla: lo de antes queda antes del aterrizaje.
     */
    private fun landed(
        s: ComfortState,
        anchor: Int,
        page: PageSpan,
        at: Long,
        bounds: ChunkBounds,
    ): ComfortStep {
        val landing = landingAnchor(anchor, page)
        return ComfortStep(
            state = s.copy(anchor = landing, floor = landing, page = page, shownAt = at, run = null),
            effects = closing(s.run, bounds),
        )
    }

    /** La regla de permanencia de G581 sobre la página que se deja, y luego [settled]. */
    private fun forward(
        s: ComfortState,
        e: ComfortEvent.TurnedForward,
        bounds: ChunkBounds,
        rules: ComfortRules,
    ): ComfortStep {
        val from = maxOf(s.anchor, s.page.first)
        val to = s.page.end
        val shown = (e.at - s.shownAt).coerceAtLeast(0L)
        val step = when {
            // relectura: todo lo de esta página está por detrás del ancla
            from >= to -> ComfortStep(s.copy(page = e.to, shownAt = e.at), emptyList())
            // salto: se pasó antes de poder leerla, así que el suelo se queda donde estaba
            shown < rules.dwellNanos(to - from) -> ComfortStep(
                state = s.copy(anchor = e.to.first, page = e.to, shownAt = e.at, run = null),
                effects = closing(s.run, bounds),
            )
            else -> counted(s, from, to, minOf(shown, rules.visitCapNanos), bounds).let { passed ->
                passed.copy(state = passed.state.copy(page = e.to, shownAt = e.at))
            }
        }
        return settled(step, bounds)
    }

    /**
     * Las palabras `[from, to)` de una página pasada con tiempo, con [credited] nanosegundos repartidos entre ellas por
     * palabras (G622). Cada tramo dentro de un trozo continúa el run si es de ese trozo y su frontera es el principio
     * del tramo; si no, se cierra el que hubiera y se abre otro, con su primer fragmento guardado ya (G580). Un tramo
     * que llega al final de su trozo lo cierra. El ancla y el suelo pasan a [to].
     */
    private fun counted(
        s: ComfortState,
        from: Int,
        to: Int,
        credited: Long,
        bounds: ChunkBounds,
    ): ComfortStep {
        val effects = mutableListOf<ComfortEffect>()
        var run = s.run
        var nextRun = s.nextRun
        var a = from
        while (a < to) {
            val chunk = bounds.chunkOf(a)
            val chunkEnd = bounds.endOf(chunk)
            val b = minOf(to, chunkEnd)
            val nanos = shareOf(credited, b - from, to - from) - shareOf(credited, a - from, to - from)
            val current = run
            val next = if (current != null && current.chunk == chunk && current.frontier == a) {
                current.copy(frontier = b, pendingNanos = current.pendingNanos + nanos)
            } else {
                effects += closing(current, bounds)
                val opened = ComfortRun(nextRun++, chunk, startWord = a, savedEnd = b, frontier = b, pendingNanos = 0L)
                val start = bounds.startOf(chunk)
                effects += ComfortEffect.Open(opened.id, chunk, startWord = a - start)
                effects += ComfortEffect.Save(
                    run = opened.id,
                    chunk = chunk,
                    fromWord = a - start,
                    toWord = b - 1 - start,
                    activeNanos = nanos,
                )
                opened
            }
            if (b == chunkEnd) {
                effects += finished(next, bounds)
                run = null
            } else {
                run = next
            }
            a = b
        }
        return ComfortStep(s.copy(anchor = to, floor = to, run = run, nextRun = nextRun), effects)
    }

    /**
     * Atrás: el ancla vuelve al suelo —con un run abierto, su frontera—, y [settled] la sube a la primera palabra de
     * la página si empieza más adelante. Sin un salto antes, el ancla ya estaba en el suelo y no cambia nada; tras un
     * salto, la página saltada se puede contar. Atrás a otro trozo ([toOtherChunk], G623) es un aterrizaje en la
     * primera palabra de la página, que solo baja el suelo: si quedaba más atrás, por un salto, se queda.
     */
    private fun backward(
        s: ComfortState,
        e: ComfortEvent.TurnedBackward,
        bounds: ChunkBounds,
    ): ComfortStep {
        val step = if (toOtherChunk(s, e.to, bounds)) {
            ComfortStep(
                state = s.copy(
                    anchor = e.to.first,
                    floor = minOf(s.floor, e.to.first),
                    page = e.to,
                    shownAt = e.at,
                    run = null,
                ),
                effects = closing(s.run, bounds),
            )
        } else {
            ComfortStep(s.copy(anchor = s.floor, page = e.to, shownAt = e.at), emptyList())
        }
        return settled(step, bounds)
    }

    /**
     * Si atrás a [to] es atrás a otro trozo (G623): su primera palabra cae en un trozo anterior al del run abierto o,
     * sin run, al de `ancla − 1`. Sin run y desde una página de fin no lo es nunca: ahí el ancla es la palabra que
     * sigue al capítulo, o el total del libro, y si el último trozo es más corto que la última página, esta empieza en
     * uno anterior; volver a aterrizar en ella volvería a contar los trozos que cruza.
     */
    private fun toOtherChunk(
        s: ComfortState,
        to: PageSpan,
        bounds: ChunkBounds,
    ): Boolean {
        val run = s.run
        return when {
            run != null -> bounds.chunkOf(to.first) < run.chunk
            s.page.kind != PageKind.TEXT -> false
            else -> bounds.chunkOf(to.first) < bounds.chunkOf(s.anchor - 1)
        }
    }

    /**
     * La misma lectura, paginada de nuevo. Si la página nueva contiene la primera palabra de la anterior, no mide nada
     * y el ancla es la de siempre, `max(página.first, suelo)`, que tras un salto deja contar lo saltado que la página
     * nueva enseña; pero la visita vuelve a empezar, porque lo que se ve es otro: la página nueva puede tener más
     * palabras que la vieja, y el tiempo que esta estuvo a la vista no dice nada de las que no tenía (G581). Si no, no
     * es la misma lectura sino un sitio distinto, y se trata como un salto: igual que aterrizar en la primera palabra
     * de la página nueva.
     */
    private fun repaginated(
        s: ComfortState,
        e: ComfortEvent.Repaginated,
        bounds: ChunkBounds,
    ): ComfortStep {
        val first = s.page.first
        val holds = e.page.first == first || first in e.page.first until e.page.end
        return if (holds) {
            // con un run abierto el suelo es su frontera, que no está antes de la página: el ancla no se mueve
            ComfortStep(s.copy(anchor = maxOf(e.page.first, s.floor), page = e.page, shownAt = e.at), emptyList())
        } else {
            landed(s, e.page.first, e.page, e.at, bounds)
        }
    }

    /** Segundo plano: se guarda lo leído con tiempo que faltaba, y la sesión sigue abierta. */
    private fun backgrounded(
        s: ComfortState,
        bounds: ChunkBounds,
    ): ComfortStep {
        val run = s.run ?: return ComfortStep(s, emptyList())
        return ComfortStep(s.copy(run = run.copy(savedEnd = run.frontier, pendingNanos = 0L)), saving(run, bounds))
    }

    /**
     * Si tras un cambio de página la página a la vista empieza después del ancla, las palabras de en medio no están en
     * ella: el ancla pasa a la primera palabra de la página y el run se cierra, porque ya no sigue de corrido. Es un
     * salto, así que el suelo no se mueve y lo de en medio se puede contar volviendo a ello. Con el lector, que
     * siempre pasa a la página contigua, solo ocurre al volver atrás tras un salto, y entonces no hay run.
     */
    private fun settled(
        step: ComfortStep,
        bounds: ChunkBounds,
    ): ComfortStep {
        val s = step.state
        return if (s.anchor >= s.page.first) {
            step
        } else {
            step.copy(
                state = s.copy(anchor = s.page.first, run = null),
                effects = step.effects + closing(s.run, bounds),
            )
        }
    }
}

/** Cierra [run] sin completar, guardando antes lo que faltaba; nada si no hay run. */
private fun closing(
    run: ComfortRun?,
    bounds: ChunkBounds,
): List<ComfortEffect> = if (run == null) {
    emptyList()
} else {
    saving(run, bounds) + ComfortEffect.Finish(run.id, completed = false, continuedToEnd = false)
}

/** Cierra [run], que ha llegado al final de su trozo: entero si empezó en su palabra 0, continuado si no. */
private fun finished(
    run: ComfortRun,
    bounds: ChunkBounds,
): List<ComfortEffect> {
    val start = bounds.startOf(run.chunk)
    return saving(run, bounds) +
        ComfortEffect.Finish(run.id, completed = run.startWord == start, continuedToEnd = run.startWord > start)
}

/**
 * El fragmento de lo leído con tiempo que [run] tiene sin guardar, `[savedEnd, frontier)` en palabras locales y
 * con su tiempo; nada si no le queda nada: nunca sale un fragmento de 0 palabras.
 */
private fun saving(
    run: ComfortRun,
    bounds: ChunkBounds,
): List<ComfortEffect> {
    if (run.savedEnd >= run.frontier) return emptyList()
    val start = bounds.startOf(run.chunk)
    return listOf(
        ComfortEffect.Save(
            run = run.id,
            chunk = run.chunk,
            fromWord = run.savedEnd - start,
            toWord = run.frontier - 1 - start,
            activeNanos = run.pendingNanos,
        ),
    )
}

/** El ancla de un aterrizaje, acotada a su página: ni antes de su primera palabra ni después de la siguiente. */
private fun landingAnchor(
    anchor: Int,
    page: PageSpan,
): Int = anchor.coerceIn(page.first, page.end)

/**
 * La parte de [total] que corresponde a [part] palabras de [whole], redondeada hacia abajo. Se reparte por
 * acumulados —el tramo `[a, b)` se lleva `shareOf(b) − shareOf(a)`—, así que las partes suman exactamente [total]
 * y ninguna es negativa. Sin desbordar: `total % whole · part` es menor que `whole²`.
 */
private fun shareOf(
    total: Long,
    part: Int,
    whole: Int,
): Long = total / whole * part + total % whole * part / whole
