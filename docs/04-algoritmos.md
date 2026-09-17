# 04 — Algoritmos del motor

Todo lo de este documento vive en `:engine:*`, es Kotlin puro y es testeable en JVM.

---

## 1. Tokenización del español

Base de todo lo demás. No es trivial y hacerla mal envenena las métricas.

```kotlin
data class Token(
    val start: Int, val end: Int,          // offsets en el texto original
    val kind: Kind,                        // WORD, NUMBER, PUNCT, PARAGRAPH_BREAK
    val trailingPunct: String,             // ",", ".", ";", "…", ")", "»"
    val syllables: Int,                    // solo WORD
    val isSentenceStart: Boolean,
    val isSentenceEnd: Boolean,
    val isParagraphEnd: Boolean,
    val isFunctionWord: Boolean,           // artículos, preposiciones, conjunciones, pronombres átonos
    val isRare: Boolean,                   // fuera de las N más frecuentes — ver §5.2
)
```

Reglas específicas del español que hay que resolver:

| Caso | Tratamiento |
|---|---|
| `¿` `¡` | Se adjuntan a la palabra siguiente, no van sueltas |
| `«…»` `—` (raya de diálogo) | La raya de diálogo abre unidad, no la cierra |
| Abreviaturas (`Sr.`, `etc.`, `pág.`, `art.`) | Lista de excepciones: el punto **no** termina frase |
| Números con decimales (`3,14`) y miles (`1.000`) | Un solo token, sin romper la frase |
| Enclíticos (`dármelo`) | Un token |
| Guion de unión (`teórico-práctico`) | Un token; distinto del guion de corte de línea (doc. 05) |
| Siglas (`ONU`, `EE. UU.`) | `EE. UU.` con espacio fino: no rompe frase |

### 1.1 Conteo de sílabas

Aquí el español juega a nuestro favor: **es silábicamente regular y contable con reglas**, a diferencia del inglés, donde los contadores son heurísticas que fallan un 10–15 %. Esto da métricas de dificultad y de duración mucho más fiables.

```kotlin
object SpanishSyllables {
    private const val STRONG = "aáeéoó"
    private const val WEAK   = "iíuúü"
    private val VOWELS = (STRONG + WEAK).toSet()

    /** Cuenta núcleos silábicos resolviendo diptongos, triptongos e hiatos. */
    fun count(word: String): Int {
        val w = word.lowercase()
        var count = 0
        var i = 0
        while (i < w.length) {
            if (w[i] !in VOWELS) { i++; continue }
            count++                                   // un núcleo nuevo
            // absorber el grupo vocálico si forma diptongo/triptongo
            var j = i + 1
            while (j < w.length && w[j] in VOWELS) {
                val prev = w[j - 1]; val cur = w[j]
                val hiatus =
                    (prev in STRONG && cur in STRONG) ||            // a-é-re-o
                    (prev in "íúÍÚ") || (cur in "íúÍÚ")             // dí-a, ba-úl: tilde rompe diptongo
                if (hiatus) break
                j++                                                 // diptongo: mismo núcleo
            }
            i = j
        }
        return count.coerceAtLeast(1)
    }
}
```

Casos de prueba obligatorios: `pa-ís` = 2, `a-é-re-o` = 4, `cui-da-do` = 3, `bui-tre` = 2, `con-cen-tra-ción` = 4, `dí-a` = 2, `ciu-dad` = 2, `pin-güi-no` = 3, `a-hí` = 2 (la *h* intercalada no impide el hiato marcado por tilde).

---

## 2. Algoritmo RSVP: duración de cada ítem

### 2.1 Base

```
msPorPalabra = 60000 / WPM
```

A 500 WPM son 120 ms. Pero esa fórmula, aplicada tal cual a todas las palabras, es el error que hace que RSVP se sienta entrecortado: «de» y «extraordinariamente» reciben el mismo tiempo, y ninguno de los dos es el adecuado.

### 2.2 Dos modos, comparables por diseño

```kotlin
sealed interface TimingMode {
    /** Todas las palabras casi igual. Sirve de condición de control. */
    data object Constant : TimingMode
    /** Duración modulada por longitud, puntuación y posición. */
    data class Natural(val params: NaturalParams) : TimingMode
}

data class NaturalParams(
    val lengthWeight: Double = 0.35,      // peso del término de longitud
    val referenceChars: Double = 5.0,     // longitud media de palabra en español ≈ 4,8–5,2
    val syllableWeight: Double = 0.15,
    val commaExtraMs: Int = 30,
    val semicolonExtraMs: Int = 60,
    val periodExtraMs: Int = 100,
    val paragraphExtraMs: Int = 200,
    val rareWordExtraMs: Int = 25,        // fuera de las 5.000 más frecuentes
    val sentenceInitialFactor: Double = 1.05,
    val minMs: Int = 60,                  // suelo absoluto: por debajo, un fotograma a 60 Hz ya no alcanza
    val maxFactor: Double = 3.0,          // tope RELATIVO: ninguna palabra dura más de 3 × la duración base
)
```

**Por qué el tope es relativo.** Con un tope absoluto de 400 ms, cualquier velocidad por debajo de 150 WPM (400 ms por palabra) es imposible: a 100 WPM la duración base es de 600 ms y todas las palabras se recortan, así que se presenta a 150 WPM diga lo que diga el ajuste. El tope existe para que una palabra rara al final de párrafo no se eternice, y eso es una proporción de la duración base, no una cifra fija. A 450 WPM, `3 × 133 ms` da los mismos 400 ms de antes.

Las duraciones se calculan en `Double` y solo se pasan a nanosegundos al construir la línea temporal (doc. 02 §2.3). Redondear a milisegundos enteros aquí mete un error de hasta el 0,7 % por palabra a 850 WPM, que en modo constante no se compensa.

```kotlin
fun durationMillis(token: Token, wpm: Int, mode: TimingMode, p: NaturalParams): Double {
    val base = 60_000.0 / wpm
    if (mode is TimingMode.Constant) return base.coerceAtLeast(p.minMs.toDouble())

    val chars = token.end - token.start
    val lengthFactor = 1.0 + p.lengthWeight * ((chars - p.referenceChars) / p.referenceChars)
    val syllableFactor = 1.0 + p.syllableWeight * ((token.syllables - 2.0) / 2.0)
    val positionFactor = if (token.isSentenceStart) p.sentenceInitialFactor else 1.0

    var ms = base * lengthFactor.coerceIn(0.7, 1.9) * syllableFactor.coerceIn(0.8, 1.5) * positionFactor

    ms += when {
        token.isParagraphEnd -> p.paragraphExtraMs
        token.isSentenceEnd  -> p.periodExtraMs
        ";" in token.trailingPunct || ":" in token.trailingPunct -> p.semicolonExtraMs
        "," in token.trailingPunct -> p.commaExtraMs
        else -> 0
    }
    if (token.isRare) ms += p.rareWordExtraMs

    return ms.coerceIn(p.minMs.toDouble(), base * p.maxFactor)
}
```

### 2.3 La corrección que casi nadie hace

Si se añaden pausas por puntuación y se recortan duraciones con `coerceIn`, **el WPM real deja de ser el pedido**. Una página con mucha puntuación se lee más despacio de lo anunciado. Cuando el usuario cree que ha leído a 500 WPM y ha leído a 430, todos los experimentos del documento 08 quedan contaminados.

Solución: **renormalizar el bloque entero**, buscando el factor de escala `k` que hace que la suma de las duraciones **ya acotadas** cuadre con el total pedido. Reescalar y volver a acotar un número fijo de veces no basta: cada recorte en el suelo o en el tope deshace parte del ajuste y el bucle puede terminar lejos del objetivo. La suma acotada es monótona en `k`, así que una bisección encuentra el factor exacto.

```kotlin
fun normalize(durations: DoubleArray, wordCount: Int, targetWpm: Int, p: NaturalParams): DoubleArray {
    val base = 60_000.0 / targetWpm
    val lo = p.minMs.toDouble()
    val hi = base * p.maxFactor
    // hay solución si el suelo queda por debajo de la base y hay al menos un ítem por palabra
    require(lo < base && p.maxFactor >= 1.0 && durations.size >= wordCount)
    val targetTotal = wordCount * base

    fun total(k: Double) = durations.sumOf { (it * k).coerceIn(lo, hi) }   // creciente en k

    var a = 0.0
    var b = 1.0
    while (total(b) < targetTotal) b *= 2
    repeat(50) {                                    // 50 bisecciones: error numérico despreciable
        val m = (a + b) / 2
        if (total(m) < targetTotal) a = m else b = m
    }
    return DoubleArray(durations.size) { (durations[it] * b).coerceIn(lo, hi) }
}
```

Y aun así el WPM **real** que se guarda en la sesión es `palabras / tiempo activo medido`, no el nominal. Los dos se guardan por separado (doc. 03 §2.3).

### 2.4 Test de propiedad obligatorio

> Para cualquier texto de más de 200 palabras y cualquier WPM entre 100 y 900, el WPM efectivo del bloque debe estar dentro del ±2 % del nominal en modo natural, y del ±0,5 % en modo constante.

La propiedad se comprueba dos veces: sobre las duraciones nominales que devuelve `normalize`, y sobre la línea temporal ya cuantizada de `PresentationScheduler` a 60, 90 y 120 Hz. La segunda es la que habría detectado el error de cuantización del doc. 02 §2.3. Con el tope relativo y la bisección, una simulación con prosa española entre 100 y 900 WPM da desviaciones por debajo del 0,1 % en los dos niveles: 1.320 bloques de 200–600 palabras para las duraciones nominales, y bloques de 400 palabras a 60, 90 y 120 Hz para la línea temporal cuantizada.

---

## 3. ORP / OVP

### 3.1 Estrategias

```kotlin
fun interface OvpStrategy {
    /** Índice de carácter (0-based) que se alinea con el ancla. */
    fun anchorIndex(word: String): Int

    companion object { /* registro por id, para poder guardarlo en la sesión */ }
}
```

**1. Centro geométrico** — condición de control. `floor((n−1)/2)`.

**2. Un poco a la izquierda del centro** — la implementación clásica por tramos, la que usan las apps tipo Spritz:

```kotlin
object LeftOfCenter : OvpStrategy {
    override fun anchorIndex(word: String) = when (word.length) {
        0, 1 -> 0
        in 2..5 -> 1
        in 6..9 -> 2
        in 10..13 -> 3
        else -> 4
    }
}
```

**3. Proporcional a la longitud** — continua, sin escalones:

```kotlin
class Proportional(private val p: Double = 0.35, private val maxIndex: Int = 5) : OvpStrategy {
    override fun anchorIndex(word: String) =
        if (word.length <= 1) 0   // sin esto, coerceIn(0, -1) lanza una excepción con la cadena vacía
        else (p * (word.length - 1)).roundToInt().coerceIn(0, minOf(word.length - 1, maxIndex))
}
```

**4. Configurable** — `p`, desplazamiento fijo, tope, y opción de ignorar signos iniciales (`¿`, `«`, comillas) para que no desplacen el ancla.

**5. A/B** — alterna entre dos estrategias con una semilla guardada, para comparación ciega dentro de la misma sesión.

Y **6. OFF**: la palabra se centra por su centro óptico y no hay marcador.

### 3.2 Lo que de verdad hace falta: anclar en píxeles, no en índices

Elegir la letra es la parte fácil. La difícil es que **esa letra caiga siempre en el mismo píxel**, que es la única justificación real del ORP (doc. 01 §2.5).

Con fuente proporcional hay que medir. Con `TextMeasurer` de Compose:

```kotlin
class OrpLayout(
    private val measurer: TextMeasurer,
    private val style: TextStyle,
) {
    /** Desplazamiento horizontal, en px, que hay que aplicar a la palabra
     *  para que el centro del glifo ancla caiga sobre anchorX. */
    fun offsetFor(word: String, anchorIndex: Int, anchorX: Float): Float {
        val layout = measurer.measure(AnnotatedString(word), style)
        val left  = layout.getHorizontalPosition(anchorIndex, usePrimaryDirection = true)
        val right = layout.getHorizontalPosition(anchorIndex + 1, usePrimaryDirection = true)
        val glyphCenter = (left + right) / 2f
        return anchorX - glyphCenter
    }
}
```

Cuatro problemas prácticos y su solución:

| Problema | Solución |
|---|---|
| Medir en cada fotograma provoca tirones | Se precalculan **todos** los offsets del bloque en `Dispatchers.Default` antes de empezar y se guardan en un `FloatArray` (doc. 02 §5) |
| Palabras muy largas se salen por un lado | Si `offset + anchoTexto > anchoDisponible`, se reduce el desplazamiento y se marca el ítem como `anchorRelaxed = true`; queda registrado en `PresentationSample` para poder auditarlo |
| Palabras más largas que la pantalla | Se parten por sílaba con guion visible (`extraordi-` / `-nariamente`) y cada parte recibe una fracción de la duración |
| Acentos y `ñ` desplazan la métrica vertical | Se fija `includeFontPadding = false` y un `lineHeight` explícito para que la línea base no salte entre `casa` y `ñandú` |

### 3.3 Test de anclaje (captura de pantalla)

Roborazzi renderiza las palabras `a`, `de`, `casa`, `lectura`, `cerebro`, `comprensión`, `internacional`, `extraordinariamente` y comprueba que **el píxel del ancla es el mismo en las ocho**, con tolerancia de 1 px. Es la prueba objetiva de que el modo ORP hace lo que dice. Si falla, el modo ORP miente y hay que desactivarlo.

---

## 4. Agrupación por fijaciones

### 4.1 El problema

Dado un texto y un objetivo de *N* palabras por fijación, partirlo en grupos que (a) no rompan palabras, (b) queden cerca del objetivo, (c) prefieran cortar donde el corte es natural, y (d) **quepan en el ancho disponible en píxeles**.

Un `chunked(N)` ingenuo genera grupos horribles: `["y una", "buena capacidad", "de"]`. Se resuelve con programación dinámica minimizando un coste.

### 4.2 Coste

```kotlin
data class ChunkCost(
    val widthWeight: Double = 1.0,        // desviación respecto al ancho objetivo
    val functionWordPenalty: Double = 3.0,// cortar dejando una palabra funcional al final
    val orphanPenalty: Double = 6.0,      // dejar una sola palabra corta suelta
    val punctuationBonus: Double = -2.5,  // cortar tras coma/punto es bueno
    val paragraphBonus: Double = -8.0,
    val overflowPenalty: Double = 50.0,   // no cabe en pantalla: casi prohibido
)
```

```kotlin
data class ChunkConfig(
    val targetPx: Float,
    val maxPx: Float,
    val maxSpan: Int = 6,                  // modo 4: 2–6 palabras (doc. 07 §3; decisión en doc. 10 §52).
                                           // En §4.4 se pasa el nº de palabras de la línea, para que k = 1 quepa
    val cost: ChunkCost = ChunkCost(),
)

class Chunker(private val config: ChunkConfig, private val widthOf: (Int, Int) -> Float) {

  fun chunk(tokens: List<Token>): List<IntRange> {
    val (targetPx, maxPx, maxSpan, cost) = config
    val n = tokens.size
    val best = DoubleArray(n + 1) { Double.MAX_VALUE }.also { it[0] = 0.0 }
    val from = IntArray(n + 1)

    for (end in 1..n) {
        for (start in maxOf(0, end - maxSpan) until end) {
            if (best[start] == Double.MAX_VALUE) continue
            val w = widthOf(start, end)
            var c = cost.widthWeight * ((w - targetPx) / targetPx).let { it * it }
            if (w > maxPx) {
                if (end - start > 1) continue          // varias palabras que no caben: rama muerta
                c += cost.overflowPenalty              // una sola palabra más ancha que la pantalla:
            }                                          // se admite penalizada, o `end` quedaría inalcanzable
                                                       // y `from` devolvería rangos basura
            val last = tokens[end - 1]
            if (last.isFunctionWord) c += cost.functionWordPenalty
            if (end - start == 1 && last.end - last.start <= 3) c += cost.orphanPenalty
            if (last.trailingPunct.isNotEmpty()) c += cost.punctuationBonus
            if (last.isParagraphEnd) c += cost.paragraphBonus
            if (best[start] + c < best[end]) { best[end] = best[start] + c; from[end] = start }
        }
    }
    return reconstruct(from, n)
  }

  /** Recorre `from` hacia atrás desde n hasta 0 y devuelve los rangos en orden. */
  private fun reconstruct(from: IntArray, n: Int): List<IntRange> =
      generateSequence(n) { if (it == 0) null else from[it] }
          .zipWithNext { end, start -> start until end }
          .toList().reversed()
}
```

Complejidad `O(n · maxSpan)` — lineal en la práctica. Para un capítulo de 10.000 palabras, unos pocos milisegundos.

### 4.3 Duración de un grupo

**No** es `N × msPorPalabra`. Presentar tres palabras juntas no cuesta el triple que una: hay un coste fijo de aparición y un coste variable por contenido. Modelo:

```
msGrupo = a + b · caracteres
```

donde `a` (coste fijo de fijación, por defecto 80 ms) y `b` se derivan del WPM objetivo resolviendo para que el total del bloque cuadre. Al hacerlo así, el modo agrupado y el modo palabra a palabra **son comparables al mismo WPM nominal**, que es lo que exige el experimento D.

Se ofrecen dos variantes y se guarda cuál se usó:
- `ChunkTiming.Proportional`: `msGrupo = Σ duraciones individuales` (más lento, más conservador).
- `ChunkTiming.FixedPlusLinear`: el modelo `a + b·c` de arriba (la recomendada).

### 4.4 Modo "2 y 3 fotos por renglón"

Variante que trabaja sobre **líneas ya maquetadas**, no sobre el flujo de palabras:

1. Se maqueta el párrafo con el `TextMeasurer` y se obtienen las líneas reales.
2. Cada línea se parte en *k* zonas (k = 3, luego 2, luego 1) con el mismo coste de arriba, pero con `targetPx = anchoLinea / k` y `maxSpan = palabras de la línea`.
3. El punto de fijación de cada zona se coloca en el OVP de la zona: se aplica la estrategia elegida al grupo tratado como unidad, o simplemente en su centro si `orpEnabled = false`.
4. La guía visual resalta la zona activa y se **atenúa progresivamente** según `guideLevel`:

| guideLevel | Qué se ve |
|---|---|
| 3 | Zona activa resaltada con fondo + punto de fijación marcado + resto del texto atenuado |
| 2 | Zona activa resaltada, resto legible |
| 1 | Solo un punto de fijación tenue, sin resalte de zona |
| 0 | Nada. Solo el ritmo temporal |

La bajada de nivel de guía la propone el sistema adaptativo cuando la comprensión se mantiene tres sesiones en el nivel actual. Responde a "no hacer que el usuario dependa permanentemente de una guía".

---

## 5. Dificultad del texto en español

Compuesto de tres familias de indicadores, todas calculables sin red:

### 5.1 Legibilidad clásica

**Szigriszt-Pazos / escala INFLESZ** (validada para el español por Barrio-Cantalejo et al., 2008):

```
I = 206,835 − 62,3 · (S / P) − (P / F)
```
donde `S` = sílabas totales, `P` = palabras, `F` = frases.

| I | Etiqueta INFLESZ |
|---|---|
| 0–40 | Muy difícil |
| 40–55 | Algo difícil |
| 55–65 | Normal |
| 65–80 | Bastante fácil |
| 80–100 | Muy fácil |

**Fernández Huerta** se calcula también como segundo indicador, pero con una advertencia registrada en el código: existen versiones discrepantes de sus coeficientes en la bibliografía divulgativa, así que se usa solo como señal secundaria y nunca como única base de una decisión.

### 5.2 Indicadores léxicos

- Longitud media de palabra (caracteres y sílabas).
- Longitud media de frase.
- **Proporción de palabras raras**: fuera de las 5.000 más frecuentes según SUBTLEX-ESP (Cuetos et al., 2011), empaquetado como lista comprimida en `assets/` (~60 KB con las 20.000 primeras y su rango).
- Densidad de sufijos de abstracción: `-ción`, `-sión`, `-idad`, `-ismo`, `-encia`, `-miento`. Indicador tosco pero sorprendentemente útil para separar divulgación de texto académico en español.
- Densidad de subordinación: conectores (`aunque`, `mediante`, `en tanto que`, `por cuanto`, `dado que`) por cada 100 palabras.

### 5.3 Puntuación compuesta

```kotlin
fun difficultyScore(m: TextMetrics): Double {          // 0 = fácil, 1 = muy difícil
    val inflesz   = (1.0 - (m.inflesz / 100.0)).coerceIn(0.0, 1.0)
    val sentence  = ((m.meanSentenceLength - 12) / 28.0).coerceIn(0.0, 1.0)
    val rare      = (m.rareWordRatio / 0.25).coerceIn(0.0, 1.0)
    val abstract  = (m.abstractSuffixRatio / 0.08).coerceIn(0.0, 1.0)
    val subord    = (m.subordinationDensity / 6.0).coerceIn(0.0, 1.0)
    return 0.30 * inflesz + 0.20 * sentence + 0.25 * rare + 0.10 * abstract + 0.15 * subord
}
```

Los pesos son **una conjetura razonada, no una verdad**. Están en la configuración avanzada, y hay una pantalla de calibración en la que el usuario marca 20 textos como fáciles/medios/difíciles y el sistema reajusta los pesos por regresión. Sin esa calibración, el compuesto es una escala ordinal decente y nada más.

### 5.4 Del género a la velocidad esperada

La velocidad óptima no es la misma para `"El perro cruzó el jardín"` que para `"La inhibición competitiva modifica la cinética enzimática"`. Cada bucket `(modo × género)` tiene su propio estado adaptativo (doc. 03 §2.7), y dentro del género la dificultad ajusta el objetivo:

```
wpmObjetivo(texto) = sustainableWpm(bucket) · (1 − 0,45 · (difficultyScore − mediaDelBucket))
```

acotado al ±25 % para que un texto atípico no descoloque la sesión.

---

## 6. Entrenamiento adaptativo

Tres capas con horizontes temporales distintos. El error habitual es implementar solo la primera y llamarlo adaptativo.

```
┌─ MACRO (programa) ─── semanas ── niveles, sesiones de sondeo, plan semanal
│  └─ MESO (entre sesiones) ─ sesiones ── curva psicométrica por bucket
│     └─ MICRO (dentro de sesión) ─ bloques ── escalera adaptativa
```

### 6.1 Capa MICRO — escalera ponderada dentro de la sesión

Método clásico de psicofísica: la escalera ponderada arriba-abajo de Kaernbach (1991), que converge a una proporción de aciertos arbitraria eligiendo la razón entre pasos.

Para converger a una comprensión objetivo *p*:

```
pasoArriba / pasoAbajo = (1 − p) / p
```

Con p = 0,85: por cada acierto el WPM sube `s`; por cada fallo, baja `s · (0,85/0,15) ≈ 5,7 s`. Asimetría fuerte, y es la correcta: la escalera se asienta donde la tasa de acierto vale 0,85.

**El ensayo es la pregunta, no el bloque.** La fórmula de Kaernbach supone ensayos binarios que se aciertan con probabilidad *p*. Un bloque con varias preguntas no lo es: si "subir" significa "comprensión del bloque ≥ 0,85", con 6 preguntas eso exige 6 de 6, y la escalera se asienta donde la tasa de acierto por pregunta es del **97 %**, no del 85 % (con 3 preguntas, del 95 %). Por eso cada pregunta cuenta como un ensayo: un acierto aporta `+s·(1 − p)`, un fallo `−s·p`, y la suma se normaliza para que un bloque perfecto suba exactamente `s`. La deriva esperada es nula cuando la tasa de acierto vale *p*. En simulación, con 3 y con 6 preguntas por bloque, converge a 0,85.

```kotlin
class ComprehensionStaircase(
    /** Tasa de acierto BRUTA por pregunta a la que debe converger. Los umbrales se configuran en
     *  escala bruta (doc. 10 §175a), así que el objetivo entra tal cual: 0,85 es 0,85. */
    private val targetItemAccuracy: Double,
    private var stepWpm: Double = 25.0,
    private val minStep: Double = 5.0,
) {
    private var reversals = 0
    private var lastDirection = 0
    private val reversalWpms = mutableListOf<Double>()

    /** [correctWeight] y [totalWeight]: suma ponderada (doc. 06 §6) de aciertos y de preguntas
     *  del bloque, sin la pregunta trampa. */
    fun next(currentWpm: Double, correctWeight: Double, totalWeight: Double): Double {
        require(totalWeight > 0.0)
        val p = targetItemAccuracy
        val delta = stepWpm * (correctWeight - p * totalWeight) / (totalWeight * (1 - p))
        val dir = if (delta >= 0) +1 else -1
        if (lastDirection != 0 && dir != lastDirection) {
            reversals++; reversalWpms += currentWpm
            if (reversals % 2 == 0) stepWpm = (stepWpm * 0.7).coerceAtLeast(minStep)
        }
        lastDirection = dir
        return currentWpm + delta
    }

    /** Umbral estimado: media de las últimas reversiones (se descartan las dos primeras). */
    fun threshold(): Double? =
        reversalWpms.drop(2).takeIf { it.size >= 4 }?.average()
}
```

Limitación honesta: cada bloque necesita su propia medida de comprensión, y con 2–3 preguntas por bloque el ruido es enorme. Por eso la escalera **no fija** el WPM de la sesión siguiente por sí sola; solo aporta una observación más a la capa meso.

### 6.2 Capa MESO — curva psicométrica por bucket

Esta es la que responde de verdad al punto 24 del encargo.

Se modela la comprensión como función decreciente del WPM:

```
C(w) = A / (1 + exp((w − w50) / s))
```

- `A` = asíntota superior: la mejor comprensión que este usuario alcanza en este género, aunque lea lentísimo. **Casi nunca es 1,0** —con ítems reales, ronda 0,90–0,95— y suponer que lo es sesga todo lo demás.
- `w50` = WPM en el que la comprensión cae a `A/2`.
- `s` = anchura de la transición. Un `s` pequeño significa una caída brusca: hay una velocidad límite muy definida.

Ajuste **online** por mínimos cuadrados amortiguados sobre las últimas *K* observaciones (K = 40), con prior informado por la línea base:

```kotlin
class PsychometricFit(
    private var A: Double = 0.92,
    private var w50: Double = 450.0,
    private var s: Double = 90.0,
) {
    fun update(obs: List<Observation>, priorWeight: Double = 3.0) { /* Levenberg-Marquardt */ }
    fun predict(wpm: Double) = A / (1 + exp((wpm - w50) / s))
    /** Máximo WPM con comprensión predicha ≥ objetivo. */
    fun sustainableWpm(target: Double): Double =
        if (target >= A) 0.0 else w50 + s * ln(A / target - 1)
}
```

**Escala de los umbrales** (doc. 10 §175a). El objetivo se configura y se muestra en comprensión **bruta**, que es la que ve el usuario. La curva se ajusta sobre comprensión **corregida por azar** (§7.1), porque el modelo tiende a 0 y la bruta tiende al nivel de azar, así que el objetivo se convierte antes de usarlo: `corrected(0,85; k = 4) = 0,80`. La escalera de la capa micro (§6.1) no convierte nada, porque trabaja pregunta a pregunta y ahí la tasa ya es bruta.

Sobre el ejemplo del encargo:

| Sesión | WPM | Comprensión bruta | Corregida (k = 4) |
|---|---|---|---|
| 1 | 350 | 94 % | 92,0 % |
| 2 | 370 | 93 % | 90,7 % |
| 3 | 390 | 91 % | 88,0 % |
| 4 | 410 | 88 % | 84,0 % |
| 5 | 430 | 81 % | 74,7 % |

El ajuste por mínimos cuadrados sobre la corregida da `A = 0,927`, `w50 = 466`, `s = 25,2` (predicciones: 0,918 · 0,907 · 0,884 · 0,836 · 0,748). Con objetivo 0,85 bruto —es decir, 0,80 corregido— → **velocidad sostenible = 420 WPM**; con 0,80 bruto (0,733 corregido) → 432 WPM.

Detalle que conviene saber: ajustar la curva sobre la bruta con objetivo 0,85 da otros parámetros (`A = 0,946`, `w50 = 477`, `s = 26,4`) y **la misma velocidad sostenible**, 420 WPM. La transformación por azar es afín y la logística la absorbe casi entera. Lo que cambia es la interpretación de `A`: sobre la corregida, un `A = 0,93` dice que a este usuario le quedan preguntas sin acertar incluso leyendo despacio; sobre la bruta, ese techo se confunde con el acierto por azar.

Es decir: el sistema sitúa el punto de operación justo por encima de la zona 400–410 que describe el encargo, pero lo hace **ajustando una curva**, no contando sesiones consecutivas. La diferencia importa por tres razones: puede extrapolar a velocidades no probadas, puede dar un intervalo de confianza, y el parámetro `s ≈ 25` le dice algo que las reglas simples no ven — la transición es **estrecha**, así que este usuario tiene una velocidad límite muy definida y pasar de 430 a 450 le costará caro.

### 6.3 Reglas sencillas como red de seguridad

Con menos de 8 observaciones en un bucket, el ajuste es inestable. Hasta entonces, gobiernan las reglas configurables del punto 10 del encargo:

```kotlin
fun fallbackAdjust(state: AdaptiveState, s: SessionConfigSnapshot): Int {
    // sin ninguna comprensión medida en el bucket no hay base para mover nada
    val last = state.lastComprehension ?: return state.currentTargetWpm
    return when {
        state.consecutiveHighComprehension >= s.sessionsBeforeIncrease ->   // ≥90 % en 3 sesiones
            (state.currentTargetWpm * (1 + s.increasePercent)).roundToInt()
        last >= s.comprehensionDecreaseThreshold ->                        // 80–90 %
            state.currentTargetWpm
        else ->                                                            // <80 %
            (state.currentTargetWpm * (1 - s.decreasePercent)).roundToInt()
    }
}
```

`lastComprehension` es la comprensión de la última sesión válida del bucket (doc. 03 §2.7). Los umbrales se leen del `SessionConfigSnapshot` de la sesión que acaba de terminar, no de los ajustes actuales: así el ajuste es reproducible después.

Y cuando ya hay curva, las reglas dejan de mandar y pasan a ser una comprobación de cordura: si el ajuste propone un salto mayor del 15 % respecto a la sesión anterior, se recorta. Nadie mejora un 30 % de un día para otro; si el modelo lo dice, el modelo se ha equivocado.

### 6.4 Modulación por fatiga

```kotlin
fun fatigueCap(recent: List<FatigueReport>, currentWpm: Int, proposedWpm: Int): Int {
    if (recent.isEmpty()) return proposedWpm                  // average() de una lista vacía es NaN
    val last3 = recent.takeLast(3)
    val visual = last3.map { it.visualFatigue }.average()
    val mental = last3.map { it.mentalFatigue }.average()
    return when {
        visual >= 7 || mental >= 7 -> minOf(proposedWpm, (currentWpm * 0.90).roundToInt())  // frenar
        visual >= 5 || mental >= 5 -> minOf(proposedWpm, currentWpm)                        // no subir
        else -> proposedWpm                                                                  // vía libre
    }
}
```

Las dos ramas limitantes se miden contra la velocidad **actual**, no contra la propuesta. Sin `currentWpm`, "no subir" devolvía la propuesta tal cual, igual que "vía libre", y "frenar" dejaba pasar una subida si la propuesta superaba en más de un 11 % a la actual.

Y una regla más dura: **si la fatiga visual media supera 7 en tres sesiones seguidas, la app propone reducir la duración de la sesión antes que la velocidad**, y muestra el dato de Benedetto et al. (2015) sobre la caída de la tasa de parpadeo en RSVP. La fatiga no es un adorno del cuestionario: es una variable de control.

### 6.5 Capa MACRO — mesetas y sondeos

**Detección de meseta.** Regresión lineal sobre la velocidad sostenible de las últimas 8 sesiones del bucket. Si la pendiente no difiere significativamente de 0 (con la dispersión propia del histórico) → `plateauDetected = true`.

**Qué hacer entonces.** No insistir con más de lo mismo. El sistema propone, en este orden:

1. **Sesión de sondeo**: un bloque corto al 115 % de la velocidad sostenible, para comprobar si el techo se ha movido sin que lo notáramos. Una de cada cinco sesiones.
2. **Cambiar de palanca**: si la velocidad está estancada, subir palabras por fijación o bajar el nivel de guía, en lugar de subir WPM.
3. **Cambiar de género**: mesetas específicas de un tipo de texto son frecuentes; entrenar en otro género y volver.
4. **Descanso**: si además la fatiga sube, proponer dos días sin entrenamiento. Es una recomendación legítima y casi ninguna app la hace.

**Validación del controlador.** `tools/simulator` genera usuarios sintéticos con curva psicométrica conocida, ruido en las respuestas y deriva lenta del techo, y ejecuta 200 sesiones simuladas. Criterios de aceptación: (a) la velocidad sostenible estimada converge a menos del 8 % del valor verdadero en ≤ 25 sesiones; (b) no oscila más del 10 % entre sesiones consecutivas; (c) sigue una deriva verdadera del +15 % con menos de 6 sesiones de retraso. Si no cumple, el algoritmo no entra en la app.

---

## 7. Métricas

### 7.1 Comprensión corregida por azar

Con 4 opciones, acertar al azar da 25 %. Comparar condiciones con la proporción bruta es comparar ruido.

```kotlin
fun corrected(raw: Double, optionCount: Int): Double {
    val chance = 1.0 / optionCount
    return ((raw - chance) / (1 - chance)).coerceIn(0.0, 1.0)
}
```

Un 60 % bruto con 4 opciones es un **47 % corregido**. La app muestra el bruto (es el que el usuario entiende) y usa el corregido para todo cálculo interno. Ambos se guardan.

### 7.2 Velocidad efectiva

```kotlin
sealed interface ScoreFormula {
    val id: String
    fun effectiveWpm(wpm: Double, comprehension: Double, optionCount: Int): Double

    /** La del encargo. Simple y legible. */
    data object Linear : ScoreFormula {
        override val id = "linear_v1"
        override fun effectiveWpm(wpm: Double, c: Double, k: Int) = wpm * c
    }

    /** Recomendada por defecto: descuenta el azar. */
    data object ChanceCorrected : ScoreFormula {
        override val id = "chance_corrected_v1"
        override fun effectiveWpm(wpm: Double, c: Double, k: Int) = wpm * corrected(c, k)
    }

    /** Penaliza fuerte por debajo del umbral: leer sin entender no cuenta. */
    data class Thresholded(val floor: Double = 0.70, val exponent: Double = 2.0) : ScoreFormula {
        override val id = "thresholded_v1"
        override fun effectiveWpm(wpm: Double, c: Double, k: Int): Double {
            val cc = corrected(c, k)
            return if (cc < floor) wpm * cc * ((cc / floor).pow(exponent)) else wpm * cc
        }
    }
}
```

**Advertencia que aparece en la propia pantalla:** *«La velocidad efectiva es una métrica interna de esta aplicación, no una medida estándar reconocida. Sirve para comparar tus propias sesiones entre sí, no para compararte con nadie.»*

El `scoreFormulaId` se guarda en cada sesión, así que cambiar de fórmula **no invalida el histórico**: se recalcula todo con la nueva y se puede alternar en el dashboard.

Por qué la fórmula lineal del encargo es tramposa aunque parezca sensata: `800 × 0,55 = 440` frente a `600 × 0,90 = 540` funciona bien. Pero `1000 × 0,30 = 300` sigue siendo un número positivo y presentable para una sesión en la que el usuario no ha entendido nada. La variante `Thresholded` resuelve eso.

### 7.3 Métricas independientes de la lengua

Junto al WPM se guardan **caracteres por minuto** y **sílabas por minuto**, derivados de `charsPresented` y `syllablesPresented` en `SessionEntity` (doc. 03 §2.3). El WPM no es comparable entre español e inglés (doc. 01 §1) ni entre textos con longitudes de palabra muy distintas. Las sílabas por minuto son el indicador más estable si algún día el usuario entrena en dos lenguas.

---

## 8. Ejercicios de procesamiento y campo visual

Todos usan escalera adaptativa (§6.1) sobre el parámetro relevante, y todos devuelven un **umbral**, no un porcentaje de aciertos. Un umbral es una medida comparable entre sesiones; un porcentaje depende de la dificultad que tocara ese día.

| Ejercicio | Parámetro de la escalera | Umbral que estima |
|---|---|---|
| Detección del elemento distinto (`casa casa CASO casa`) | Tiempo de exposición | ms mínimos para 80 % de aciertos |
| Detección de palabra objetivo | Tiempo + número de distractores | ms mínimos |
| Flash de números / letras | Cantidad de dígitos a 150 ms | Amplitud máxima |
| Flash de grupo de palabras + recuerdo | Nº de palabras a exposición fija | Palabras recordadas al 80 % |
| Campo visual (detección excéntrica) | Excentricidad en grados | Excentricidad máxima al 80 % |
| Columnas | Distancia entre columnas + ritmo | Ritmo máximo sostenible |

**Sobre los grados de excentricidad.** Requieren conocer la distancia ojo-pantalla, que en un móvil es variable. Dos opciones: (a) el usuario la introduce una vez y se le pide que mantenga la postura, con recordatorio antes del ejercicio; (b) si hay cámara frontal y el usuario lo activa, se estima con la distancia interpupilar detectada (ML Kit Face Detection, en el dispositivo). La (b) es más cómoda y menos precisa. Se guarda cuál se usó, y las medidas obtenidas con métodos distintos **no se comparan en el mismo gráfico**.
