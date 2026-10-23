# 04 — Algoritmos del motor

Todo lo de este documento vive en `:engine:*`, es Kotlin puro y es testeable en JVM.

---

## 1. Tokenización del español

Base de todo lo demás. No es trivial y hacerla mal envenena las métricas.

```kotlin
data class Token(
    val start: Int, val end: Int,          // offsets del núcleo en el texto original: la palabra sin signos
    val kind: Kind,                        // WORD, NUMBER, PUNCT, PARAGRAPH_BREAK
    val leadingPunct: String,              // "¿", "¡", "«", "(", la raya de diálogo
    val trailingPunct: String,             // ",", ".", ";", "…", ")", "»"
    val syllables: Int,                    // solo WORD; 0 en las cifras
    val isSentenceStart: Boolean,
    val isSentenceEnd: Boolean,
    val isParagraphEnd: Boolean,
    val isFunctionWord: Boolean,           // artículos, preposiciones, conjunciones, pronombres átonos
    val isRare: Boolean,                   // fuera de las N más frecuentes del léxico en uso — ver §5.2
)
```

Los signos van aparte del núcleo porque el ancla del ORP se calcula sobre la palabra desnuda (§3.1, doc. 10 §45b) y la duración mira la puntuación final, no la inicial. Cuentan como palabra para el WPM las palabras y las cifras; un signo suelto (`* * *`), no.

Reglas específicas del español que hay que resolver:

| Caso | Tratamiento |
|---|---|
| `¿` `¡` | Se adjuntan a la palabra siguiente, no van sueltas |
| `«…»` `—` (raya de diálogo) | La raya de diálogo abre unidad, no la cierra. Pegada entre dos palabras, las separa: `hablaba—dijo` y `¿Vienes?—preguntó` son dos palabras, la segunda con la raya delante (G9, fase 1) |
| Abreviaturas (`Sr.`, `etc.`, `pág.`, `art.`) | Lista de excepciones del perfil de la lengua (`SpanishProfile`): el punto **no** termina frase. Las de una letra distinguen caja (`p.` es página; `A.`, una letra suelta) y `al.` solo lo es detrás de `et` |
| Iniciales de nombre (`J. R. R. Tolkien`, `Juan R. Jiménez`) | El punto no cierra si a la inicial le sigue otra o si va entre dos palabras en mayúscula; `grupo A. Los demás` sí cierra (G9) |
| Minúscula detrás (`¿Vienes? —preguntó`, `Pues... no sé`, `a las diez p. m. y luego`) | Ningún signo cierra frase si la palabra siguiente empieza en minúscula (G9). El `?`, `!` o `…` que no cierra pausa como una coma (§2.2, G11) |
| Números con decimales (`3,14`), miles (`1.000`) y ordinales (`3.º`) | Un solo token, sin romper la frase |
| Enclíticos (`dármelo`) | Un token |
| Guion de unión (`teórico-práctico`) | Un token; distinto del guion de corte de línea (doc. 05) |
| Siglas (`ONU`, `EE. UU.`) | `EE. UU.` con espacio fino es un solo token; con espacio normal, dos. En los símbolos de dos partes (`a. C.`, `EE. UU.`, `p. m.`) el punto de en medio nunca cierra frase, y el último, con espacio fino o sin él, cierra si la palabra siguiente va en mayúscula: `vive en EE. UU. Trabaja` cierra, `EE. UU. y trabaja` no. Si la segunda parte es abreviatura por sí sola (`ej.` en `p. ej.`), el último punto tampoco cierra (G9) |

Una frase termina en `.`, `?`, `!` o `…`, mirando el último signo después de quitar comillas, paréntesis y rayas de cierre (`«¿Vienes?»` cierra), y siempre al final de un párrafo, que acaba en cualquier salto de línea.

### 1.1 Conteo de sílabas

Aquí el español juega a nuestro favor: **es silábicamente regular y contable con reglas**, a diferencia del inglés, donde los contadores son heurísticas que fallan un 10–15 %. Esto da métricas de dificultad y de duración mucho más fiables.

```kotlin
object SpanishSyllables {
    private const val STRONG = "aáeéoó"
    private const val WEAK   = "iíuúü"
    private const val ACCENTED_WEAK = "íú"

    /** Cuenta núcleos silábicos resolviendo diptongos, triptongos e hiatos. */
    fun count(word: String): Int {
        // carácter a carácter: String.lowercase() puede cambiar la longitud y descuadrar los índices
        val w = CharArray(word.length) { word[it].lowercaseChar() }
        var count = 0
        var i = 0
        while (i < w.size) {
            if (!isVowel(w[i])) { i++; continue }
            count++                                   // un núcleo nuevo
            i = nucleusEnd(w, i)
        }
        return count.coerceAtLeast(1)
    }

    /** Fin del núcleo que empieza en start: absorbe el diptongo o triptongo, también a través de una h. */
    private fun nucleusEnd(w: CharArray, start: Int): Int {
        var j = start + 1
        while (true) {
            val next = if (j < w.size && w[j] == 'h') j + 1 else j        // prohi-bir: la h no separa
            if (next >= w.size || !isVowel(w[next]) || isHiatus(w[j - 1], w[next])) return j
            j = next + 1                                                 // diptongo: mismo núcleo
        }
    }

    private fun isHiatus(prev: Char, cur: Char) =
        (prev in STRONG && cur in STRONG) ||                  // a-é-re-o, co-he-te
        (prev in ACCENTED_WEAK && cur in STRONG) ||           // dí-a, pro-hí-bo
        (prev in STRONG && cur in ACCENTED_WEAK)              // pa-ís, a-hí; entre dos débiles no hay hiato

    private fun isVowel(c: Char) = c in STRONG || c in WEAK
}
```

El esbozo anterior de esta sección fallaba en dos casos, corregidos en la fase 1 según la *Ortografía* de la RAE (2010) (G10):

- **La h intercalada no rompe el diptongo**: `prohi-bir`, `ahu-mar`, `rehu-sar`. Lo que separa es la tilde (`pro-hí-bo`, `re-hú-so`, `a-hí`) o el choque de dos fuertes (`co-he-te`). El esbozo trataba la h como consonante y contaba `prohibir` con 3 sílabas.
- **Dos débiles seguidas son siempre diptongo**, lleven o no tilde: `cuí-da-te`, `des-truí`. La tilde solo marca hiato entre una débil y una fuerte. El esbozo separaba cualquier débil con tilde y contaba `cuídate` con 4.

- **Un núcleo es una vocal, un diptongo o un triptongo** (fase 2, 20-09-2026): fuerte y débil (`ai-re`), débil y fuerte (`cie-lo`), dos débiles (`ciu-dad`) o débil, fuerte y débil (`a-ve-ri-guáis`, `buey`). La primera corrección dejaba crecer el núcleo mientras no hubiera hiato, y con la h transparente encadenaba vocales que no forman ninguno de los cuatro: `rehuir` contaba 1 sílaba en lugar de 2, `cacahuete` 3 en lugar de 4, `ahuecar` 2 en lugar de 3 y `vihuela` 2 en lugar de 3. Cuando una débil sin tilde queda entre dos vocales y forma diptongo con la de detrás, abre el núcleo siguiente en vez de cerrar el anterior, como hace la división de la RAE: `re-huir`, no `rehu-ir`. La u muda de `que`, `qui`, `gue` y `gui` va con el núcleo pero no cuenta en su forma: `quie-ro` es un diptongo. El cambio mueve las sílabas de unas cuantas palabras y con ellas el INFLESZ, el Fernández Huerta y la duración natural de los textos que las tengan. Lo que separa las sesiones de antes y de después es **la fecha del cambio**, que entró el 20-09-2026: en cada dispositivo, cuándo se instaló una compilación que lo llevaba, para las sílabas y la duración, que se calculan al leer; y cuándo se midió el texto, para la dificultad, que la sesión copia del texto al empezar (doc. 03 §2.3). Esta línea decía que las identificaba su `appVersionCode`, y era falso: valía 1 en todas las compilaciones hasta el 07-10-2026, y solo distingue un código de otro desde la versión 2 (doc. 03 §2.3, G546). Y aun desde la 2 dice con qué versión se **abrió** la sesión: una retomada tras actualizar conserva la de antes aunque sus últimos fragmentos se leyeran con la nueva (G568). Tampoco las separa `difficultyFormulaId`, que es `DIFFICULTY_1` a los dos lados del cambio.

La palabra llega en NFC (doc. 05 §3.1): con la tilde como carácter combinante aparte, `í` se lee como `i` más un signo y la cuenta falla.

Casos de prueba obligatorios: `pa-ís` = 2, `a-é-re-o` = 4, `cui-da-do` = 3, `bui-tre` = 2, `con-cen-tra-ción` = 4, `dí-a` = 2, `ciu-dad` = 2, `pin-güi-no` = 3, `a-hí` = 2 (la *h* intercalada no impide el hiato marcado por tilde), `prohi-bir` = 2, `re-hú-so` = 3, `co-he-te` = 3, `cuí-da-te` = 3, `des-truí` = 2, `re-huir` = 2, `ca-ca-hue-te` = 4, `a-hue-car` = 3, `vi-hue-la` = 3.

**Partición en sílabas** (G3, fase 1). `SpanishSyllables.syllabify` parte la palabra con la misma detección de núcleos que `count`, así que las dos cuentas no pueden discrepar. Entre dos núcleos corta según las consonantes que los separan: V-V (hiato), V-CV, VC-CV, V-CCV con grupo inseparable (`ha-blar`), VC-CCV (`com-pra`) y VCC-CV (`ins-tan-te`, `obs-tá-cu-lo`). `ch`, `ll` y `rr` son una sola consonante; `tl` y `dl` se separan (`at-le-ta`), como en la norma peninsular. Con un guion de unión en medio se corta justo detrás de él; con otro signo o una cifra, no se corta. `hyphenationPoints` da los cortes que usa la partición de palabras que no caben (§3.2) y descarta los que dejarían un trozo de menos de dos caracteres: una vocal sola al principio o al final de un trozo se lee peor que la palabra entera.

**Plausibilidad** (H6, fase 2; definición aprobada el 19-09-2026). `SpanishSyllables.isPlausible` dice si una cadena podría ser una palabra española, esté o no en un diccionario. Es la cuarta regla de la reunión de palabras cortadas (doc. 05 §3.4) y nunca decide sola: la unión plausible lleva confianza 0,6 y la otra 0,4, las dos por debajo del 0,7 de doc. 10 §62b. Es plausible la cadena que:

- tiene solo letras del español (`a`–`z`, `ñ`, `á é í ó ú`, `ü`, en cualquier caja; `k` y `w` como consonantes de ataque). Un guion, una cifra, un apóstrofo, un espacio, una tilde combinante de NFD o la cadena vacía la descartan;
- lleva como mucho una tilde (la diéresis no cuenta), nunca tres letras iguales seguidas, la `q` siempre en `que`/`qui` y la `ü` solo en `güe`/`güi`;
- partida con `syllabify`, tiene en cada sílaba un **ataque** válido (vacío, una consonante, `ch`, `ll`, `rr` —no a principio de palabra—, un grupo inseparable `pr br tr dr cr gr fr pl bl cl gl fl kr kl`, o `ps`, `gn`, `mn`, `pn` solo a principio de palabra), un **núcleo** con vocal (la única palabra sin vocal es `y`) y una **coda** válida (vacía, una consonante de `b c d f g j k l m n p r s t x z`, o dos acabadas en `s` con la primera de `b d l n p r`; la `y` solo al final, en `rey`, `muy`, `hoy`; la `ñ` nunca cierra sílaba), y en la última sílaba una coda vacía o terminada en `d l n r s z j x y`, con dos consonantes finales solo si la segunda es `s` (`bíceps`).

Es conservadora a propósito: rechaza préstamos y cultismos reales (`club`, `álbum`, `déficit`, `istmo`, `récord`, `pterodáctilo`), que tienen que venir del léxico, y a cambio no propone uniones imposibles.

---

## 2. Algoritmo RSVP: duración de cada ítem

### 2.1 Base

```
msPorPalabra = 60000 / WPM
```

A 500 WPM son 120 ms. Pero esa fórmula, aplicada tal cual a todas las palabras, es el error que hace que RSVP se sienta entrecortado: «de» y «extraordinariamente» reciben el mismo tiempo, y ninguno de los dos es el adecuado.

Una sesión nueva empieza al WPM inicial de los ajustes (`defaultWpm`), 250 por defecto, cerca de la media adulta. La especificación no daba valor: 250 es **provisional** (fase 1), hasta que haya línea base y la velocidad la fije el adaptativo (§6). Una sesión retomada sigue a la velocidad de su último segmento guardado (G18).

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
    val periodExtraMs: Int = 100,         // pausa de fin de frase: un ítem propio (G2)
    val paragraphExtraMs: Int = 200,      // pausa de fin de párrafo: un ítem propio, con raya (G2)
    val rareWordExtraMs: Int = 25,        // fuera de las 5.000 más frecuentes
    val numberExtraMs: Int = 50,          // cifras (doc. 10 §46d): conjetura, a revisar con datos
    val sentenceInitialFactor: Double = 1.05,
    val minMs: Int = 60,                  // suelo absoluto: por debajo, un fotograma a 60 Hz ya no alcanza
    val maxFactor: Double = 3.0,          // tope RELATIVO: ninguna palabra dura más de 3 × la duración base
)
```

**Por qué el tope es relativo.** Con un tope absoluto de 400 ms, cualquier velocidad por debajo de 150 WPM (400 ms por palabra) es imposible: a 100 WPM la duración base es de 600 ms y todas las palabras se recortan, así que se presenta a 150 WPM diga lo que diga el ajuste. El tope existe para que una palabra rara al final de párrafo no se eternice, y eso es una proporción de la duración base, no una cifra fija. A 450 WPM, `3 × 133 ms` da los mismos 400 ms de antes.

Las duraciones se calculan en `Double` y solo se pasan a nanosegundos al construir la línea temporal (doc. 02 §2.3). Redondear a milisegundos enteros aquí mete un error de hasta el 0,7 % por palabra a 850 WPM, que en modo constante no se compensa.

```kotlin
/** Lo que dura la palabra en pantalla, sin la pausa que pueda seguirla. */
fun wordMillis(token: Token, wpm: Int, mode: TimingMode, p: NaturalParams): Double {
    val base = 60_000.0 / wpm
    if (mode is TimingMode.Constant) return base.coerceAtLeast(p.minMs.toDouble())

    val chars = token.end - token.start                   // el núcleo, sin signos
    val lengthFactor = 1.0 + p.lengthWeight * ((chars - p.referenceChars) / p.referenceChars)
    val syllableFactor =                                   // una cifra no tiene sílabas: factor neutro
        if (token.kind == Token.Kind.WORD) 1.0 + p.syllableWeight * ((token.syllables - 2.0) / 2.0) else 1.0
    val positionFactor = if (token.isSentenceStart) p.sentenceInitialFactor else 1.0

    var ms = base * lengthFactor.coerceIn(0.7, 1.9) * syllableFactor.coerceIn(0.8, 1.5) * positionFactor

    val punct = token.trailingPunct
    ms += when {
        token.isSentenceEnd -> 0                           // la pausa de frase o de párrafo es otro ítem (G2)
        ";" in punct || ":" in punct -> p.semicolonExtraMs
        "," in punct || hasInnerStop(punct) -> p.commaExtraMs   // ?, ! o … que no cierran frase (G11)
        else -> 0
    }
    if (token.isRare) ms += p.rareWordExtraMs
    if (token.kind == Token.Kind.NUMBER) ms += p.numberExtraMs

    return ms.coerceIn(p.minMs.toDouble(), base * p.maxFactor)
}

/** La pausa que sigue a la palabra; 0 si no hay ítem de pausa. */
fun pauseMillis(token: Token, wpm: Int, mode: TimingMode, p: NaturalParams): Double = when {
    mode is TimingMode.Constant -> if (token.isParagraphEnd) 60_000.0 / wpm else 0.0   // una base; sin pausa de frase
    token.isParagraphEnd -> p.paragraphExtraMs.toDouble()
    token.isSentenceEnd  -> p.periodExtraMs.toDouble()
    else -> 0.0
}
```

**Las pausas son ítems propios** (G2, fase 1). En modo natural, tras cada final de frase va un ítem que dura `periodExtraMs` y muestra un punto de fijación tenue en el ancla (doc. 10 §37c); tras cada final de párrafo, uno que dura `paragraphExtraMs` y muestra el punto y una raya (doc. 10 §36b). No se suman a la palabra: durante la pausa la palabra ya no está en pantalla. Solo hay ítem de pausa si su duración es mayor que 0. La coma, el punto y coma y los dos puntos sí alargan la palabra que los lleva, y un `?`, `!` o `…` que no cierra frase (§1: le sigue minúscula, `¿Vienes? —preguntó`) pausa como una coma (G11).

**Modo constante** (corrección al plan, 18-09-2026). Todas las palabras (y los signos sueltos) duran lo mismo, la base, sin modulación y sin pausa de frase. La pausa de párrafo sí existe, como ítem de **una** duración base con su raya, para que constante y natural se distingan por la modulación y no por la señal de párrafo. Como esa pausa no es palabra, la renormalización (§2.3) acorta todos los ítems por igual para hacerle sitio: con W palabras, P pausas de párrafo y ningún signo suelto, cada uno dura `base · W / (W + P)`; con párrafos de 40 palabras, un 2,4 % menos que la base. El suelo y el tope de `NaturalParams` acotan también el constante.

**Cifras** (doc. 10 §46d). Se centran, sin letra ancla (§3.1), y en modo natural, antes de renormalizar, duran `numberExtraMs` = 50 ms más que una palabra de su longitud con el factor de sílabas neutro: una cifra de cuatro dígitos cuesta más de leer que una palabra de cuatro letras. Los 50 ms son una **conjetura** aprobada el 18-09-2026, a revisar con datos. Se congela en el snapshot como `numberExtraMillis` (doc. 03 §2.3).

**Palabras partidas** (§3.2). La palabra se mide entera y su duración se reparte entre los trozos por los caracteres del núcleo de cada uno (G3). Cuenta como una palabra, en el primer trozo.

**Palabras raras.** `rareWordExtraMs` solo se suma con lista de frecuencias (§5.2); sin ella, ninguna palabra es rara.

La secuencia de ítems (`RsvpItems`: palabra, trozo de palabra, signo suelto, pausa de frase y pausa de párrafo) no depende del WPM. Solo las duraciones (`RsvpPlan`) cambian con él. Sí depende del modo, que decide qué pausas hay, y de la medida en pantalla, que decide qué palabras se parten (§3.2).

### 2.3 La corrección que casi nadie hace

Si se añaden pausas por puntuación y se recortan duraciones con `coerceIn`, **el WPM real deja de ser el pedido**. Una página con mucha puntuación se lee más despacio de lo anunciado. Cuando el usuario cree que ha leído a 500 WPM y ha leído a 430, todos los experimentos del documento 08 quedan contaminados.

Solución: **renormalizar**, buscando el factor de escala `k` que hace que la suma de las duraciones **ya acotadas** —palabras, trozos, signos sueltos y pausas— cuadre con el total pedido, `palabras × base`. Reescalar y volver a acotar un número fijo de veces no basta: cada recorte en el suelo o en el tope deshace parte del ajuste y el bucle puede terminar lejos del objetivo. La suma acotada es monótona en `k`, así que una bisección encuentra el factor exacto.

```kotlin
/** El factor k sobre durations[range], con wordCount palabras que empiezan en ese rango. */
fun scaleFactor(durations: DoubleArray, range: IntRange, wordCount: Int, targetWpm: Int, p: NaturalParams): Double {
    val base = 60_000.0 / targetWpm
    val lo = p.minMs.toDouble()
    val hi = base * p.maxFactor
    // hay solución si el suelo queda por debajo de la base y hay al menos un ítem por palabra
    require(lo < base && p.maxFactor >= 1.0 && range.count() >= wordCount)
    val targetTotal = wordCount * base

    fun total(k: Double) = range.sumOf { (durations[it] * k).coerceIn(lo, hi) }   // creciente en k

    var a = 0.0
    var b = 1.0
    while (total(b) < targetTotal) b *= 2
    repeat(50) {                                    // 50 bisecciones: error numérico despreciable
        val m = (a + b) / 2
        if (total(m) < targetTotal) a = m else b = m
    }
    return b        // todas las duraciones del texto se escalan por b y se acotan a [lo, hi]
}
```

**Desde dónde se renormaliza** (G1 revisado, fase 1). El plan (`RsvpPlan.build`) se renormaliza desde el ítem en que empieza el bloque hasta el final del texto, y de nuevo desde el ítem en curso cada vez que cambia el WPM: cambiar el WPM no abre otro bloque, abre un **segmento** dentro de él, con su plan. Cuentan las palabras que empiezan en ese rango; una palabra partida, una vez. Los ítems anteriores al comienzo llevan el mismo factor, para que al retroceder por delante de él duren lo mismo que los demás. Retroceder, avanzar o reiniciar no renormalizan: la línea temporal se reconstruye desde el ítem de destino (un **tramo** del planificador, doc. 02 §2.3) con las mismas duraciones.

**Límite de la renormalización** (G2, fase 1). Las pausas son ítems que no son palabras, así que el tiempo de las palabras se reparte también entre ellas. Con todo en el suelo de 60 ms, una frase de L palabras más su pausa dura `(L + 1) · 60 ms`, y el WPM más alto que se puede alcanzar es `1000 · L / (L + 1)`: 500 en un diálogo de frases de una palabra, 857 con frases de 6. En modo constante pasa lo mismo con los párrafos de pocas palabras. Por encima no hay solución exacta: el factor tiende a 0, todo queda en el suelo y el WPM nominal que resulta es menor que el pedido. No se disimula: el marcador y el panel enseñan el WPM resultante junto al pedido cuando no coinciden (doc. 10 §32c; G21).

Y aun así el WPM **real** que se guarda en la sesión es `palabras / tiempo activo medido`, no el nominal. Los dos se guardan por separado (doc. 03 §2.3); qué cuenta como palabra y cómo se pondera el nominal, en §7.4.

### 2.4 Test de propiedad obligatorio

> Para cualquier texto de más de 200 palabras y cualquier WPM entre 100 y 900, el WPM efectivo del bloque debe estar dentro del ±2 % del nominal en modo natural, y del ±0,5 % en modo constante.

Vale mientras haya solución exacta (§2.3); si no la hay, todo lo renormalizado queda en el suelo y el WPM es el máximo alcanzable, y hay otra propiedad que lo comprueba. El WPM se calcula con las palabras que escribió el generador del texto, no con las que cuenta el plan: el plan renormaliza hacia su propio recuento y dividir por él no probaría nada (fase 1).

La propiedad se comprueba dos veces: sobre las duraciones nominales del plan renormalizado (`RsvpPlan`), y sobre la línea temporal ya cuantizada de `PresentationScheduler` a 60, 90 y 120 Hz. La segunda es la que habría detectado el error de cuantización del doc. 02 §2.3. Con el tope relativo y la bisección, una simulación con prosa española entre 100 y 900 WPM da desviaciones por debajo del 0,1 % en los dos niveles: 1.320 bloques de 200–600 palabras para las duraciones nominales, y bloques de 400 palabras a 60, 90 y 120 Hz para la línea temporal cuantizada.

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

La palabra llega **desnuda**: el índice se cuenta sobre el núcleo del token (§1), sin `¿`, `¡`, `«` ni raya delante y sin signos detrás (doc. 10 §45b). Al dibujar se le suma la longitud de lo que va delante en pantalla: los signos de apertura, o el guion en un trozo que no es el primero (§3.2). Lo hace `BlockCompiler` (`:feature:reader`); sin eso, el ancla se correría un glifo en cada pregunta o diálogo. Los ids que se guardan en la sesión son `GEOMETRIC`, `LEFT_OF_CENTER`, `PROPORTIONAL`, `CUSTOM` y `AB` (`OrpStrategyId`), y no se renombran.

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

**4. Configurable** — `p`, desplazamiento fijo en letras (puede ser negativo) y tope del índice. La opción de ignorar signos iniciales ya no hace falta: la palabra llega sin ellos en todas las estrategias.

**5. A/B** — alterna entre dos estrategias (`orpAbStrategyA` y `orpAbStrategyB`; por defecto, la proporcional contra el centro geométrico) para comparación ciega dentro de la misma sesión. Alterna **por frase**: una frase entera se lee con la misma regla. Las frases van por pares y en cada par hay una de cada, en un orden que sortea `SplitMix64Random` con la semilla `orpAbSeed`, que se sortea al abrir la sesión y se congela en ella; así las dos quedan equilibradas en cualquier pasaje, con dos frases de diferencia como mucho (una por cada par cortado en los bordes). La estrategia sale del **índice de frase** en el texto, no del orden de presentación, que un retroceso cambia, y cada `presentation_sample` guarda su `orpStrategyId` (G4 y corrección al plan, 18-09-2026). El generador es SplitMix64 (Steele, Lea y Flood, 2014) y no `kotlin.random.Random`, cuya secuencia para una semilla solo está garantizada dentro de una misma versión de Kotlin: el reparto tiene que poder reconstruirse con la semilla guardada años después. `OrpTest` fija un vector de prueba (G20, fase 1).

Y **6. OFF**: la palabra se centra por su centro óptico y no hay marcador.

Con cualquier estrategia, **las cifras y los signos sueltos se centran** sobre el ancla, sin letra marcada (doc. 10 §46d).

**Color del marcador** (decidido el 18-09-2026). Cada tema del lector tiene su color de ancla, ajustado a su fondo para superar el 4,5:1 (el oscuro y el de alto contraste comparten uno): un color único no pasa de ~3,8:1 en el peor de los cuatro fondos. Las guías (doc. 10 §42b) también llevan el color de su tema. La sesión congela los dos (`anchorColorArgb`, `guideColorArgb`, doc. 03 §2.3) y `ReaderColorsTest` vigila el contraste del ancla.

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
| Palabras que no caben con su letra ancla sobre el ancla, quepan o no enteras en pantalla | Se parten por sílaba con guion visible (§1.1), con los menos cortes posibles: en cada paso, el más lejano cuyo trozo, con su guion y sus signos y anclado por **su propia** letra, cabe. Cada trozo recibe una parte de la duración proporcional a sus caracteres (§2.2). Desplazar el ancla es la opción que doc. 10 §44 descartó (su c) |
| Ni el trozo más corto cabe | Solo entonces se relaja el ancla: se reduce el desplazamiento y el ítem se marca como `anchorRelaxed = true`; queda registrado en `PresentationSample` para poder auditarlo |
| Acentos y `ñ` desplazan la métrica vertical | Se fija `includeFontPadding = false` y un `lineHeight` explícito para que la línea base no salte entre `casa` y `ñandú` |

Partir se decide con la palabra anclada (corrección al plan, 18-09-2026). Con el ORP encendido en su estrategia por defecto (proporcional, `p = 0,35`; al instalar viene apagado) y los demás valores por defecto (Atkinson Hyperlegible Next a 34 sp, margen de 24 dp, ancla al 42 % del ancho) en un móvil de 411 dp, `extraordinariamente` cabe en pantalla, pero no con su `o` sobre el ancla: se parte en `extraordinariamen-` / `-te`, y cada trozo cae con su letra en el píxel del ancla. Con el ORP apagado la palabra se centra, y solo se parte si no cabe entera.

La aritmética de la colocación (`AnchorPlacement`) vive en `:engine:orp` y se prueba en JVM; la medida con `TextMeasurer` y la elección de los cortes, en `BlockCompiler` (`:feature:reader`).

### 3.3 Test de anclaje (captura de pantalla)

Roborazzi renderiza las palabras `a`, `de`, `casa`, `lectura`, `cerebro`, `comprensión`, `internacional`, `extraordinariamente` y comprueba que **el píxel del ancla es el mismo en las ocho**, con tolerancia de 1 px. Es la prueba objetiva de que el modo ORP hace lo que dice. Si falla, el modo ORP miente y hay que desactivarlo.

Es `AnchorStabilityTest` (`:feature:reader`), con la configuración de §3.2: ORP proporcional encendido y, por lo demás, los valores por defecto (Atkinson Hyperlegible Next a 34 sp, margen de 24 dp, ancla al 42 %) en un móvil de 411 dp. Ahí `extraordinariamente` va en dos trozos (§3.2), así que se comprueban nueve ítems, y además que ninguno se relaja. Se comprueba dos veces: sobre los desplazamientos que calcula `BlockCompiler` con un `TextMeasurer` real, y con la captura de los ítems apilados, que Roborazzi compara con `src/test/screenshots/anchor_stability.png`.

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
    val sentenceCrossPenalty: Double = 4.0,// llevarse por delante un final de frase (doc. 10 §50b), una vez por cada uno
)
```

**Frase sí, párrafo nunca (doc. 10 §50b+d, fase 4).** Un grupo puede cruzar un final de frase pagando `sentenceCrossPenalty` por cada uno que quede dentro; un final de **párrafo** no tiene peso porque no se cruza nunca: es una frontera dura del `Chunker`, que descarta cualquier candidato que la lleve dentro (el esbozo de arriba solo la premiaba, y un premio se puede pagar), y un salto de párrafo es siempre un ítem suelto. El 4,0 está entre la palabra funcional (3,0) y la huérfana (6,0), de forma que un ajuste de ancho muy bueno pueda pagarlo y uno mediocre no; es 🟦 una conjetura de la fase 4 (doc. 09 §11, G62).

**Los anchos son píxeles medidos (doc. 10 §47c).** `widthOf` es el ancho de los tokens tal y como se pintan, con sus espacios, medido con la letra del lector. En el modo 4, `targetPx` es el número de palabras por fijación por el ancho medio de una palabra **de ese texto con esa letra**, y `maxSpan` es ese mismo número: «3 palabras/fijación» es un tope, no una cuenta (G70). `maxPx` lo pone el lado más corto del ancla real del grupo, no un 35 % supuesto: las estrategias de ORP ponen tope al índice, así que cada grupo elegido se mide una vez con su ancla y el que no cabe se vuelve a partir (G71).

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

**Lo que fijó la fase 4** (doc. 09 §11):
- **La igualdad con el modo 2 sale del objetivo, no de la fórmula** (G63). Los dos modos apuntan al mismo total, `palabras × 60 000 / WPM`, que no depende de cuántos ítems haya. La igualdad tiene una precondición: a 900 WPM con grupos de dos, el coste fijo de 80 ms puede no caber. Entonces `fit.exact` es falso y el bloque sale **más lento, nunca más rápido** (doc. 10 §32c).
- **`b` no se vuelve negativa para cuadrar** (G64): recortarle tiempo al contenido sería inventarse velocidad. El techo de un grupo es `maxFactor × base × palabras del grupo`, no el de una palabra.
- **`c` son letras y cifras** (G65), con la definición de `TextMetrics.charCount` (§7.3), para una palabra, un trozo o un grupo: la `b` se resuelve sobre una sola unidad.
- **En `FixedPlusLinear` las pausas conservan su duración** y no entran en el reparto; en `Proportional` se escalan como en el modo 2 (G66).
- **Los grupos viven en `RsvpItems` y `RsvpPlan`** (G67), la línea temporal del modo 2, y no en una propia: el experimento D compara dos disposiciones y no dos implementaciones. Con grupos, `wordsIn` cuenta las palabras que **empiezan** en cada ítem (n en un grupo), `firstItemOf` y `firstItemOfWord` devuelven el ítem que **contiene** el token o la palabra, y `wordIndex` de un ítem sin palabras es el del anterior (G68).

### 4.4 Modo "2 y 3 fotos por renglón"

Variante que trabaja sobre **líneas ya maquetadas**, no sobre el flujo de palabras:

1. Se maqueta el párrafo con el `TextMeasurer` y se obtienen las líneas reales.
2. Cada línea se parte en *k* zonas (k = 3, luego 2, luego 1) con el mismo coste de arriba, pero con `targetPx = anchoColumna / k` y `maxSpan = palabras de la línea`. Con el ancho de la **columna** y no el del texto de la línea (G76): con el segundo, el último renglón corto de un párrafo saldría en tres zonas de una palabra. Con k = 1 la zona es el renglón entero por construcción; con k ≥ 2 el número de zonas puede no ser exactamente k, porque el coste es un objetivo de ancho y no una cuenta.
3. El punto de fijación de cada zona se coloca en el OVP de la zona: se aplica la estrategia elegida al grupo tratado como unidad, con el mismo resolutor que el modo 4 (la estrategia A/B incluida), o simplemente en su centro si `orpEnabled = false`. Las estrategias cuentan sobre el texto de la zona con sus signos, así que pueden señalar un signo o un espacio: un signo de cierre o el espacio llevan el punto a la última letra de la palabra anterior, y uno de apertura a la primera de la siguiente (G78).
4. La guía visual resalta la zona activa y se **atenúa progresivamente** según `guideLevel`:

| guideLevel | Qué se ve |
|---|---|
| 3 | Zona activa resaltada con fondo + punto de fijación marcado + resto del texto atenuado |
| 2 | Zona activa resaltada, resto legible |
| 1 | Solo un punto de fijación tenue, sin resalte de zona |
| 0 | Nada. Solo el ritmo temporal |

La tabla es la del modo 5 y así se implementó en la fase 4 (G74): el nivel 2 no lleva punto. El modo 4 no la sigue al pie de la letra: doc. 07 §2.2 pone su punto tenue con `guideLevel ≥ 2`, y con guía 1 no hay punto. La incoherencia entre los dos documentos se deja escrita, no se resuelve (G73).

**Una zona es un grupo del modo 4** (G75): la misma línea temporal, el mismo reparto del tiempo de §4.3, el mismo registro y los mismos tramos. La maquetación no pone guiones de corte, pero sí parte palabras —tras el guion de un compuesto, o una más ancha que la columna—: el token es del renglón donde empieza y su zona se corta en el borde de ese renglón (G77).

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

`P` y `S` cuentan solo las palabras, no las cifras: una cifra no tiene sílabas (§1), y con ella en `P` y fuera de `S` un texto con muchas cifras daba un índice por encima de 100 (G14, fase 1). Las cifras siguen contando para el WPM. Sin palabras o sin frases no hay índice.

| I | Etiqueta INFLESZ |
|---|---|
| 0–40 | Muy difícil |
| 40–55 | Algo difícil |
| 55–65 | Normal |
| 65–80 | Bastante fácil |
| 80–100 | Muy fácil |

**Fernández Huerta** se calcula también como segundo indicador, pero con una advertencia registrada en el código: existen versiones discrepantes de sus coeficientes en la bibliografía divulgativa, así que se usa solo como señal secundaria y nunca como única base de una decisión. La que se calcula es la corregida por Law (2011), `L = 206,84 − 60 · (S / P) − 1,02 · (P / F)`, que arregla el signo de la original de 1959, con las mismas `S` y `P` sin cifras.

### 5.2 Indicadores léxicos

- Longitud media de palabra (caracteres y sílabas).
- Longitud media de frase.
- **Proporción de palabras raras**, sobre las palabras sin cifras (G20): las que quedan fuera de las 5.000 formas más frecuentes de FrequencyWords 2018 (Hermit Dave, sacada de OpenSubtitles 2018; CC BY-SA 4.0, compatible con GPLv3). Va recortada a esas 5.000 (~65 KB de texto) como recurso de `:engine:tokenizer` (`SpanishFrequencyList`), con la atribución en `NOTICE.txt`, junto al fichero, y en `THIRD_PARTY.md`; `lexiconId = "FREQUENCYWORDS_ES_2018@5000"`, porque el umbral cambia qué palabras son raras tanto como la lista. SUBTLEX-ESP (Cuetos et al., 2011) se descartó porque solo se distribuye para investigación. Es una lista de lengua hablada: entre las 5.000 hay nombres propios frecuentes en el cine, y quedan fuera palabras corrientes por escrito (`amplia`) (P7, cerrado el 19-09-2026).
  Sin lista (`NoLexicon`, `lexiconId = "NONE"`) ninguna palabra es rara y la proporción es nula, no cero (§5.3). Así quedan los textos y las sesiones anteriores al 19-09-2026, y así mide `SpanishProfile()` sin argumentos, que es el de los tests.
  Desde la **fase 2** se empaqueta la lista **entera, 50.000 formas** (~650 KB), y no sus 5.000 primeras líneas. El motivo está en la ingesta: para decidir si `concen-` y `tración` son una palabra partida a final de línea hace falta preguntar si `concentración` existe, y la respuesta con 5.000 formas era «no» para media prosa culta (doc. 05 §3.4). Son dos preguntas distintas sobre la misma lista, y el léxico las separa: **existe** mira las 50.000, **es rara** sigue mirando el puesto 5.000. Por eso `lexiconId` no cambia —`"FREQUENCYWORDS_ES_2018@5000"`, con el umbral en el id— y `rareWordRatio` sigue siendo comparable con lo medido en la fase 1: las palabras raras son exactamente las mismas de antes.
- Densidad de sufijos de abstracción, sobre las palabras sin cifras (G20): `-ción`, `-sión`, `-idad`, `-ismo`, `-encia`, `-miento` y sus plurales (`-ciones`, `-idades`…), con al menos tres letras delante, para que `mismo` o `sismo` no cuenten; el precio es que tampoco cuentan `acción`, `nación` ni `visión`. Indicador tosco pero sorprendentemente útil para separar divulgación de texto académico en español.
- Densidad de subordinación: conectores (`aunque`, `mediante`, `en tanto que`, `por cuanto`, `dado que`) por cada 100 palabras. **Defecto conocido, sin corregir**: con solo cinco conectores frente a un máximo de 6 por cada 100 palabras (§5.3), el término casi no pesa en el compuesto. Queda abierto, sin decidir cómo arreglarlo.

### 5.3 Puntuación compuesta

```kotlin
fun difficultyScore(m: TextMetrics): Double {          // 0 = fácil, 1 = muy difícil
    val inflesz   = m.inflesz?.let { (1.0 - it / 100.0).coerceIn(0.0, 1.0) } ?: 0.5   // sin índice: media
    val sentence  = ((m.meanSentenceLength - 12) / 28.0).coerceIn(0.0, 1.0)
    val abstract  = (m.abstractSuffixRatio / 0.08).coerceIn(0.0, 1.0)
    val subord    = (m.subordinationDensity / 6.0).coerceIn(0.0, 1.0)
    val known = 0.30 * inflesz + 0.20 * sentence + 0.10 * abstract + 0.15 * subord
    val rare  = m.rareWordRatio?.let { (it / 0.25).coerceIn(0.0, 1.0) }
    return if (rare == null) known / (1.0 - 0.25)      // sin léxico: los otros cuatro pesos, renormalizados
           else known + 0.25 * rare
}
```

**Sin lista de frecuencias** (corrección al plan, 18-09-2026) no hay proporción de palabras raras: el término se omite y los otros cuatro pesos se renormalizan para seguir sumando 1 (INFLESZ 0,40; frase 0,27; abstracción 0,13; subordinación 0,20), en lugar de contar las raras como cero, que abarataría todos los textos. `TextEntity` guarda `rareWordRatio` nulo y el `lexiconId` con que se midió, así que un texto medido sin lista se distingue de uno medido con ella.

Los pesos son **una conjetura razonada, no una verdad**. Están en la configuración avanzada, y hay una pantalla de calibración en la que el usuario marca 20 textos como fáciles/medios/difíciles y el sistema reajusta los pesos por regresión. Sin esa calibración, el compuesto es una escala ordinal decente y nada más.

### 5.4 Del género a la velocidad esperada

La velocidad óptima no es la misma para `"El perro cruzó el jardín"` que para `"La inhibición competitiva modifica la cinética enzimática"`. Cada bucket —familia de modo × familia de género desde la fase 5 (doc. 10 §92b, G96)— tiene su propio estado adaptativo (doc. 03 §2.7), y dentro del género la dificultad ajusta el objetivo:

```
wpmObjetivo(texto) = sustainableWpm(bucket) · (1 − 0,45 · (difficultyScore − mediaDelBucket))
```

acotado al ±25 % para que un texto atípico no descoloque la sesión.

**Pendiente, sin fase asignada** (cierre de la fase 5): el ajuste por dificultad no está hecho. `SuggestedStart` devuelve el objetivo del bucket, o el sondeo anunciado, sin corregirlo por la dificultad del texto, y la media de dificultad del bucket no se guarda. Es una decisión abierta, no un olvido: cambia el objetivo de cada sesión, y con él lo que la curva observa.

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

**Fase 5.** `ComprehensionStaircase` está en `:engine:adaptive` tal cual, con un test que la hace converger a 0,85 con tres y con seis preguntas por bloque sobre un lector simulado de semilla fija (doc. 08 §6.2). Mientras una sesión sea un solo bloque no tiene dónde mover el WPM: la observación de la sesión entra directamente en la capa meso, y la escalera espera a la sesión de varios bloques de doc. 07 §7.1.

**Fase 6.** La sesión de varios bloques llega y la escalera **sigue sin mover el WPM dentro de la sesión**: el plan fija el WPM de cada paso al planificar, una vez, con el objetivo de su bucket (`SuggestedStart`), y el par de los bloques 4 y 5 tiene que ir al mismo WPM para ser la condición de doc. 07 §7.1. Cada lectura con preguntas observa en la capa meso, y el par, una vez: sus dos pasos son una sola observación (§6.6).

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

**Lo que fijó la fase 5** (`PsychometricFit`, `:engine:adaptive`; las decisiones, en doc. 09 §12):

- **El ajuste** es Levenberg–Marquardt amortiguado sobre las últimas K = 40 observaciones del bucket, cada una pesada por sus ítems que puntúan, con los parámetros recortados a A ∈ [0,3; 1], w50 ∈ [50; 2 000] y s ∈ [5; 500]. El prior entra como penalización cuadrática `priorWeight · Σ((θ − θ₀)/escala)²`, con escalas (A 0,1; w50 250; s 100) 🟦 calibradas con lectores simulados: con escalas más estrechas el codo de un lector en 590 se quedaba en 540 tras cuarenta bloques. Con `priorWeight = 0` el ajuste reproduce el ejemplo de arriba: A 0,9274, w50 465,9, s 25,19 y 419,6 WPM, y también la versión sobre la bruta. Hay un peso por recencia opcional (`recencyHalfLife`, 0,5^(edad/vida media)) que **se queda apagado**: la rejilla del simulador (§6.5) no lo justificó.
- **Qué sesiones son observación**: las libres y las del programa, medidas y dentro del análisis. La línea base, los experimentos y las pruebas de transferencia pasan por el controlador sin observación —solo cuenta su fatiga, que es de la persona—: la línea base da el prior, y un experimento no debe mover el objetivo de nadie.
- **La fatiga que ve el cierre de una sesión** es la que había al cerrarla —hasta su propio informe, o hasta su fin si no lo tiene—, también cuando el barrido la aplica tarde: la misma regla que la reconstrucción del estado, que repite el historial con lo guardado desde el prior del bucket y el objetivo anterior del primer ajuste (con el `minWpm` de hoy, que el snapshot no congela).
- **La observación** es el bloque con preguntas: su WPM en el eje de su familia de modo (doc. 03 §6), su comprensión corregida y su peso. La curva gobierna con **8 observaciones en la ventana** (doc. 10 §87b), contadas en bruto; `fitConfidence = n/(n + 8)` sube con ellas y vale 0,5 justo cuando la curva empieza a mandar. Desde la fase 6, el bloque es el **paso** de lectura con preguntas inmediatas, y el par de los bloques 4 y 5 cuenta una (§6.6).
- **La incertidumbre.** El «±» de doc. 07 §7.4 es el error típico de la velocidad sostenible por el método delta sobre la covarianza `(JᵀWJ + P)⁻¹·σ²`, con `σ² = max(residual/(n − 3), 0,15)`: el suelo 🟦 es el ruido de un ítem en escala corregida, y sin él cinco puntos sintéticos daban «±2», una precisión inventada. Se recorta a 2 000 cuando la covarianza no es definida positiva, nunca a «±0».
- **El prior de un bucket** se guarda con su estado (doc. 03 §2.7) y no se rehace: por defecto (0,92; 450; 90), y con línea base **w50 = WPM basal + 2·s** 🟦 —una lectura cómoda con comprensión alta está unas dos anchuras por debajo del codo— con el objetivo de partida en el WPM basal. Con el prior por defecto la asíntota casi no baja aunque los datos sean planos a 0,5 corregido (se queda en ~0,90): el ajuste prefiere ensanchar la transición a bajar A, así que «objetivo inalcanzable» solo aparece con un prior bajo. 🟦, escrito aquí para que nadie lo tome por una medida.
- **El objetivo se convierte con la *k* que congeló la sesión** (`optionCount` del snapshot), no con la de la configuración del motor: si la ventana mezclara sesiones con distinta *k*, el objetivo convertido no casaría con las observaciones.
- **Objetivo inalcanzable.** Si la asíntota ajustada queda por debajo del objetivo corregido, la sostenible sería 0 y leer más despacio tampoco lo alcanza: el motivo es `TARGET_UNREACHABLE`, gobiernan las reglas de §6.3 con la bruta de la sesión, la sostenible no se enseña y una serie de ceros no es una meseta. Una sostenible negativa (A apenas sobre el objetivo, transición ancha) se recorta a 0 con la misma lectura.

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

**Lo que fijó la fase 5** (`FallbackRules` y `AdaptiveController`, doc. 09 §12):

- Las reglas comparan la comprensión **bruta** con los umbrales, que son brutos (doc. 10 §175a), así que `lastComprehension` guarda la bruta: la versión anterior de doc. 03 §2.7 decía «corregida» y era un error del documento.
- Las rachas y `lastComprehension` se actualizan **antes** de aplicar las reglas, para que la sesión recién terminada cuente: la tercera sesión ≥ 90 % sube en esa misma sesión. Y **una subida consume la racha**: el fragmento de arriba no puede reiniciarla (devuelve un entero) y lo hace el controlador; sin eso, seis sesiones altas seguidas subían seis veces y «tres sesiones seguidas por encima del 85 %» de doc. 07 §7.4 no era cierto.
- **El objetivo no se redondea al paso de velocidad**: el fragmento es literal (`roundToInt`) y el paso es de los botones del lector (doc. 07 §2.7). Con el paso, el 5 % de un objetivo ≤ 225 WPM no llegaba a medio paso y las reglas quedaban inertes para un lector con línea base de 200; y una sesión de «mantener» movía el objetivo medio paso. El WPM del sondeo sí va al paso.
- **El orden**, que es lo que el resumen explica al usuario: sin medida → `NOT_MEASURED` y solo cambia la fatiga; reajuste y rachas (un sondeo no las toca); propuesta —curva si hay 8 observaciones, reglas si no, `PROBE_RESULT` tras un sondeo, que devuelve el objetivo a la sostenible—; **tope del ±15 %** sobre el objetivo anterior, en las dos direcciones (`CURVE_CAPPED` si recorta a la curva; a las reglas no les hace falta, que nunca pasan del 7,5 %); **tope de fatiga** (§6.4; `FATIGUE_HOLD` o `FATIGUE_BRAKE` solo si muerde); y recorte a `[minWpm, maxWpm]`, que mandan sobre todo lo demás. El snapshot no congela `minWpm` (G22): el dominio lo pasa de los ajustes de hoy.
- Los umbrales, los porcentajes y `sessionsBeforeIncrease` se leen del `SessionConfigSnapshot` de la sesión que acaba de terminar, como decía el documento; la configuración del motor (`AdaptiveConfig`) solo lleva lo que no depende de la sesión.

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

**Lo que fijó la fase 5** (`FatigueCap`, doc. 09 §12; doc. 10 §137 c→d). `fatigueCap` es como está escrito arriba, contra la velocidad actual, y el tope que impone queda guardado en el bucket. La regla dura cuenta sesiones **seguidas** cuya fatiga visual **supera** 7 —la muestra de cada sesión, no una media, 🟦: «media» aquí y «supera 7» en doc. 10 §137 no dicen lo mismo, y con la media «seguidas» pierde sentido—, una sesión sin informe corta la racha, y la racha es de la persona y no del bucket (`user_profile.fatigueStreak`, doc. 03 §2.8). Con tres, `SHORTEN_SESSION`; con seis, `REST_TWO_DAYS` (🟦: el «si continúa» de §137d no daba cifra y se tomó el doble). Propone, no bloquea. Para «la fatiga sube» de §6.5 se compara la media de las tres últimas, visual o mental, con la de las tres anteriores. Desde la fase 6 una sesión puede tocar varios buckets, y la racha **avanza una vez por sesión**, no por bucket (§6.6).

### 6.5 Capa MACRO — mesetas y sondeos

**Detección de meseta.** Regresión lineal sobre la velocidad sostenible de las últimas 8 sesiones del bucket. Si la pendiente no difiere significativamente de 0 (con la dispersión propia del histórico) → `plateauDetected = true`.

**Qué hacer entonces.** No insistir con más de lo mismo. El sistema propone, en este orden:

1. **Sesión de sondeo**: un bloque corto al 115 % de la velocidad sostenible, para comprobar si el techo se ha movido sin que lo notáramos. Una de cada cinco sesiones.
2. **Cambiar de palanca**: si la velocidad está estancada, subir palabras por fijación o bajar el nivel de guía, en lugar de subir WPM.
3. **Cambiar de género**: mesetas específicas de un tipo de texto son frecuentes; entrenar en otro género y volver.
4. **Descanso**: si además la fatiga sube, proponer dos días sin entrenamiento. Es una recomendación legítima y casi ninguna app la hace.

**Lo que fijó la fase 5** (`PlateauDetector`, `PlateauAdvice`, doc. 09 §12):

- **La meseta** se busca sobre las últimas ocho velocidades sostenibles del bucket —las de ajustes con observación, curva activa y sostenible: una sesión sin medir repite la anterior y aplanaría la serie, y una de objetivo inalcanzable no es un punto— y solo cuando la ventana tiene al menos 15 observaciones, para que las ocho salieran de una curva activa; antes las sostiene el prior y una serie plana sería ausencia de datos. Al contraste de la *t* de Student (bilateral, 95 %, n − 2 grados de libertad) se le añade una **tolerancia de pendiente** 🟦: es meseta también si la sostenible gana menos del 3 % de su nivel en toda la ventana. La serie es suave —cada ajuste reutiliza 39 de las 40 observaciones del anterior— y la *t* sola declaraba tendencia con un +0,1 % por sesión, así que la meseta no se detectaba nunca.
- **El sondeo** va por contador, `sessionsSinceProbe`, y no por fecha (doc. 03 §2.7): toca cuando hay meseta y han pasado cuatro sesiones desde el anterior, al 115 % de la sostenible redondeado al paso y sin pasar de `maxWpm`. Es un **papel de la sesión** (`session.role = PROBE`; desde la fase 6, del paso, §6.6): su observación entra en la curva, no toca las rachas de §6.3, no cuenta para los niveles, y al terminar `PROBE_RESULT` devuelve el objetivo a la sostenible, sujeto al ±15 %. **En la página sin ritmo no hay sondeos** (`probesAllowed = false`): sin marcapasos no se puede leer a una velocidad impuesta, y anunciarlo en el resumen sería prometer una sesión que no llega. El WPM del sondeo respeta los límites del lector como el objetivo: si el tope de la sesión queda por debajo del mínimo de hoy, manda el mínimo.
- **Los consejos** salen como lista en el orden de arriba, todos los que aplican: el sondeo si toca; la palanca concreta (subir palabras por fijación hasta 3, que es donde llega el programa de doc. 07 §6, y después bajar la guía hasta 0, leídas del snapshot de la sesión); cambiar de género, siempre; y descanso si además la fatiga sube (§6.4). La interfaz los traduce; el motor no escribe cadenas.

**Validación del controlador.** `tools/simulator` genera usuarios sintéticos con curva psicométrica conocida, ruido en las respuestas y deriva lenta del techo, y ejecuta 200 sesiones simuladas. Criterios de aceptación: (a) la velocidad sostenible estimada converge a menos del 8 % del valor verdadero en ≤ 25 sesiones; (b) no oscila más del 10 % entre sesiones consecutivas; (c) sigue una deriva verdadera del +15 % con menos de 6 sesiones de retraso. Si no cumple, el algoritmo no entra en la app.

**Lo que midió la fase 5** (`:tools:simulator`, 21-09-2026; decisiones en doc. 09 §12, hipótesis en doc. 01 §2.12). El simulador corre el controlador de verdad, en lazo cerrado, sobre tres lectores sintéticos 🟦 —transición **estrecha** (A 0,92, w50 450, s 30), **ancha** (0,92 / 500 / 90) y **techo bajo** (0,85 / 300 / 40)—, con seis ítems binomiales por sesión, la línea base al 75 % de la sostenible verdadera, diez semillas fijas y 200 sesiones. Los tres criterios, que el documento no operacionalizaba, se leen así 🟦: (a) la estimada entra en el ±8 % y empieza a mantenerse, cinco sesiones seguidas, **en la 25 como tarde**, y el error medio de las sesiones 25–50 no pasa del 8 %; (b) ningún salto de la estimada de una sesión a la siguiente pasa del 10 % desde la 25, en todas las realizaciones; (c) tras un escalón del +15 % **de la sostenible** en la sesión 60, la estimada vuelve a la banda del ±8 % y se mantiene en menos de 6 sesiones; (a) y (c) en el 90 % de las realizaciones de cada lector. Los nueve pares lector × criterio son tests del CI con estos umbrales tal cual (doc. 10 §159a); los que no se cumplen están desactivados con su cifra.

| Lector | (a) converge | (b) oscila | (c) sigue la deriva |
|---|---|---|---|
| Estrecha | **sí**: sesión 15, error 5,2 % | **sí**: 4,7 % | no: 38 sesiones al 90 % |
| Ancha | no: sesión 67, error 12,7 % | **sí**: 7,0 % | no: 77 |
| Techo bajo | no: sesión 99, error 27,6 % | no: 18,1 % | no: 72 |

**Tres de nueve.** Lo que se probó para mejorarlo, y por qué no cambió nada, que es lo que la decisión de §159a necesita saber:

- **Olvidar antes** —peso por recencia (`recencyHalfLife`), ventana de 20— recorta algo el retraso de (c) y rompe (b): con menos observaciones la estimada salta más.
- **Explorar** —subir el objetivo como las reglas de §6.3 aunque mande la curva (`exploreOnHighStreak`), o sondear tras una racha alta (`probeOnHighStreak`)— no mueve (c): el disparador (tres sesiones de 6/6 seguidas) salta cada 30–40 sesiones y la sesión explorada lee una sola vez un 5 % más deprisa. Los dos interruptores existen y están **apagados**, con el motivo `CURVE_EXPLORE` preparado.
- **Detectar el cambio** —un CUSUM sin estado sobre los residuos de la ventana que, si salta, reajusta solo con lo posterior (`changeDetection`)— tampoco: con un umbral que no dispara con el ruido no detecta el escalón a tiempo, y con uno que sí lo detecta dispara de 7 a 8 veces por cada 100 sesiones estables y rompe (b). Existe y está **apagado**.

La causa, con los números: con este diseño de lecturas —cuatro sesiones a la sostenible y como mucho un sondeo al 115 %—, seis ítems por sesión dan muy poca información sobre dónde está el cruce. La cota de Cramér–Rao del cruce, con 240 ítems leídos a la sostenible, es de 8,8 / 26,5 / 26,1 WPM (2,2 / 8,1 / 13,8 %): ningún estimador insesgado alcanza el 8 % de (a) en el lector de techo bajo leyendo así. Y la aproximación asintótica de Lorden para el retraso de **detección** de un cambio, con una falsa alarma cada 100 sesiones, da unas 14 / 129 / 396 sesiones. Son cotas **de este diseño**, no del criterio: leyendo siempre al 115 % de la sostenible el lector estrecho bajaría a unas 4,6 sesiones —al precio de leer con un 58 % de comprensión bruta en cada sesión—, y con más ítems por sesión las cotas bajan con la raíz de su número. **Decidido el 23-09-2026** (doc. 10 §159): **el algoritmo entra en la app** con los criterios cumplidos en tres pares de nueve, y lo que no se cumple queda escrito aquí, con su cifra y su causa. Los criterios no se reescriben para que pasen: los nueve pares siguen en el CI con los umbrales de arriba, los seis que fallan desactivados con lo medido, y si un cambio del motor los hace pasar se reactivan. Lo que la app enseña no depende de ellos: la velocidad sostenible sale siempre con su ±, que con seis ítems por sesión es ancho, y cada ajuste dice su motivo. La validación de verdad pasa a los datos de este usuario (doc. 01 §2.12). Quedan abiertos, sin decidir, cambiar el diseño de lecturas —más sondeos por encima de la sostenible— o de preguntas —más ítems por sesión—, que bajarían las cotas y costarían comprensión en esas sesiones o corpus.

**Arreglado por el camino:** el tope del 15 % se calcula en decimal exacto; en coma flotante, 400 × 1,15 daba 459,99… y el tope recortaba un WPM de más en veintidós objetivos entre 100 y 880.

### 6.6 Por pasos: la sesión de varios bloques (fase 6)

Desde `lectio.db` v7 cada lectura vive en su **paso** (`session_step`: su texto, su modo, su configuración congelada, su papel, su WPM del plan y su comprensión), y una sesión completa o corta (doc. 07 §7.1–7.2) lee varios textos en varios modos. El adaptativo y los niveles leen los pasos y no la fila de la sesión. En una sesión de un texto el paso 0 es el espejo de la sesión, así que para ellas —todas las anteriores a la v7 y las libres de hoy— sale exactamente lo que salía.

- **La observación es el paso de lectura con preguntas inmediatas**: en una sesión con plan, las lecturas que un paso de preguntas `IMMEDIATE` nombra (`aboutStepIndex`), se respondieran o no; en una de un texto, su paso 0. Las lecturas sin preguntas —el bloque 2 (fijaciones) y el 6 (grupos) de la completa— no observan: leen al objetivo de su bucket y no lo mueven. El paso observa si su sesión está cerrada, tiene comprensión y está **él** dentro del análisis (`excludedFromAnalysis` del paso: no completado, timing no válido, extracción baja o ahorro de batería en la sesión; desde la fase 11, además, una lectura en páginas o una lectura medida de un trozo ya empezado en páginas —las **seis causas**, en §6.8—), así que una sesión abandonada a mitad conserva las observaciones de los pasos ya medidos. Su WPM, en el eje de la familia **de su modo** (nominal con ritmo impuesto, real en la página libre); su peso, sus respuestas inmediatas que puntúan —las que cuelgan de ese paso, sin la trampa; las de retención no dicen cómo se leyó—.
- **El bucket del paso** es la familia de su modo × la familia del género **de su texto**. Una sesión toca los buckets de sus pasos que observan: la completa, el del par (palabra a palabra × el género del texto del par) y el de la lectura del nivel (página con ritmo × el de su texto).
- **Una actualización por sesión y bucket** (G113): todas las observaciones de un bucket en una sesión entran en un solo `update`, que cuenta **una sesión** para las rachas, el sondeo y la fatiga y **n observaciones** para el recuento. La configuración con que decide es la del primer paso que observa en el bucket, y la comprensión bruta que compara con los umbrales de §6.3 y guarda en `lastComprehension`, la de sus pasos observados juntos.
- **El par es una sola observación**: dos pasos del mismo bucket con el mismo WPM del plan (`targetWpm`; el lector no deja cambiarlo en ellos) juntan sus respuestas y su peso. Es exacto en el WPM —los dos se leyeron al mismo, y juntarlos no promedia velocidades—, y su comprensión es la de sus seis respuestas puntuadas juntas, como un cuestionario de seis (`Comprehension.of`, con los pesos por tipo y la *k* de la primera), no la media de las dos: la de un paso solo es la guardada en él, que es la que enseña el resumen. Cuenta **una** para las 8 observaciones de la curva y para el ± (§6.2): es una lectura a un WPM, en dos trozos con y sin ORP, no dos medidas independientes del cruce. Dos pasos del mismo bucket a WPM distintos —ningún plan de hoy los tiene— serían dos observaciones en la misma actualización; la fila de `adaptive_update` guarda entonces la media ponderada de sus WPM y su peso total, que resume y no sustituye: el historial de la curva no sale de la fila, se vuelve a sacar de los pasos.
- **El sondeo es del paso** (`session_step.role`): el plan pone a cada paso el papel de su bucket, y solo puede caer en una lectura con preguntas. El motor exige que las observaciones de una actualización sean todas de sondeo o ninguna; si un bucket mezclara, entra como sondeo, que no mueve las rachas con una comprensión leída a propósito por encima del techo.
- **Todo en una transacción**: los ajustes y los estados de todos los buckets de la sesión y la racha de fatiga del perfil, juntos o nada (`AdaptiveRepository.commitSession`). El barrido (`closedWithoutOutcome`) da por aplicada una sesión en cuanto tiene una fila en `adaptive_update`: con una escritura por bucket, una muerte del proceso tras la primera dejaba las demás sin aplicar para siempre. La idempotencia sigue siendo la del índice único: si la sesión ya dejó sus ajustes, se devuelven los guardados. Esa escritura es la **marca de «aplicada» y va la última** del cierre: los máximos del perfil y el nivel se escriben antes —repetirlos no hace daño: los máximos no bajan y el nivel se vuelve a contar desde los pasos, con el cierre de la sesión como instante de `unlockedAt` y `completedAt`—, así que si el proceso muere o algo falla a mitad, el barrido repite la sesión entera; con la marca primero, lo que quedaba detrás no lo repetía nadie. El barrido recoge las sesiones que tocan algún bucket por sus pasos, aunque la fila de la sesión no tenga modo con familia.
- **La racha de fatiga avanza una vez por sesión**: cada bucket parte de la racha del perfil con la muestra de la sesión, todos dejan la misma, y se escribe una vez, dentro de esa transacción (en la fase 5 iba después del ajuste, suelta, y una muerte del proceso entre las dos la perdía).
- **El historial y la reconstrucción** (`ReconstructAdaptiveState`) sacan las observaciones de cada sesión vista **de sus pasos**, los dos igual: las sesiones con ajuste observado en el bucket, con todas sus observaciones en él, el par como una.
- **Los niveles** (doc. 07 §6) cuentan el paso `forLevel` de las sesiones del programa —el bloque 7 de la completa, la lectura del nivel de la corta, el paso 0 de una sesión de un texto del programa—: su comprensión bruta y el género **de su texto**, con la sesión cerrada, el paso medido y dentro del análisis, y sin sondeos. La mejor sostenible del nivel es la del bucket de ese paso, si entró en la curva. Los máximos del perfil salen de los pasos medidos, cada uno por su lado y con su comprensión medida (regla 2): el mayor WPM real, el del paso más rápido; la mejor comprensión, la de la mejor **lectura**, con el par junto —el mejor de sus dos pasos de tres ítems por separado sería un porcentaje con una resolución que no hay (doc. 06 §7), y el máximo de dos medidas ruidosas la infla—.
- **La racha para proponer bajar es de sesiones del programa seguidas, no solo del nivel.** El acumulado para subir sale de los pasos que cuentan **de ese nivel** (arriba); la propuesta de bajar de doc. 07 §6 —tres por debajo del 70 % bruto, 🟦 que sean seguidas, doc. 10 §91— se mira sobre los pasos que cuentan de **todos** los niveles, ordenados por el comienzo de su sesión y, dentro de ella, por paso, y se toma la cola de los que son del nivel actual: **el primero de otro nivel la corta** (`demotionStreakOf`, y el parámetro `streak` de `LevelProgression.evaluate`). Sin eso, quien bajó del 3 al 2 con dos sesiones malas, entrenó en el 2 y volvió al 3 veía la propuesta con la primera mala del 3, sumada a dos que no eran seguidas de nada. Un paso que no cuenta —sin medir, fuera del análisis, un sondeo— no corta la racha, igual que dentro del nivel: no es una sesión que el nivel lea. Los pasos de los demás niveles se leen **solo cuando hacen falta**, es decir cuando las últimas del propio nivel ya propondrían bajar; la cola seguida es siempre un final de ellas, así que mirarla solo puede pasar el veredicto de verdadero a falso.
- **Qué no alimenta la curva** (G98 y G143, ampliado en la fase 6): la línea base —`plannedBy = BASELINE`, que solo da el prior—, los experimentos, la transferencia y, desde la fase 6, el **texto continuo en dos columnas** (`readsInColumns`: el modo 1 con `columnCount > 1`), aunque sea una lectura libre. Con renglones de unos 18 caracteres su velocidad no es la de la página libre del modo 1, y mezclarlas movería el objetivo de un bucket con una condición distinta; por lo mismo va sin marcapasos, que la habría metido en el bucket de página con ritmo, el del paso del nivel (doc. 07 §2.4). Y desde la fase 11, la **lectura en páginas** del lector cómodo (§6.8), que no es una condición de lectura: su modo no tiene familia.

### 6.7 Leer de corrido (fase 9)

Leyendo un libro de corrido (doc. 07 §2.8, doc. 08 §8) hay **una sesión por trozo** —la sesión es la unidad de medida y el trozo la del libro (doc. 03 §2.3)— y **ninguna lleva preguntas**: al acabar un trozo empieza el siguiente, sin resumen y sin cuestionario. Lo que eso le hace al adaptativo es a propósito, y conviene saberlo antes de leer solo así:

- **Cada trozo se cierra sin medir, y el adaptativo lo recibe como `NOT_MEASURED`** (§6.3). No es una observación de la curva, no mueve el objetivo, no toca las rachas de comprensión de §6.3 —ni las alarga ni las corta— y no cuenta para los niveles, que solo leen sesiones del programa (doc. 07 §6). El barrido de pendientes escribe igual un `adaptive_update` `NOT_MEASURED` **por trozo**. Tampoco se programa ninguna sonda de retención: solo se programan al escribir una comprensión (doc. 06 §7). **Si solo se lee de corrido, el adaptativo no aprende nada**, y es lo honesto: medir sigue a un toque, porque un trozo abierto desde la ficha se lee con sus preguntas.
- **El sondeo no se consume.** El primer trozo de cada tanda pide su velocidad con `SuggestedStart(allowProbe = false)` y papel `STANDARD`: sin preguntas, un sondeo al 115 % de la sostenible (§6.5) no dice nada. El que estuviera anunciado se queda para la próxima lectura que pueda llevarlo —trozo a trozo o en «Entrenar»—, porque una sesión sin medir no toca `sessionsSinceProbe`; si nunca se mide, no llega nunca. Los trozos siguientes de la tanda heredan el WPM en curso sin volver a preguntar: un salto de velocidad a mitad de libro no lo ha pedido nadie.
- **La racha de fatiga se pone a cero con cada trozo encadenado.** De corrido no se pregunta la fatiga, y una sesión sin informe corta la racha, que es la regla de §6.4 (`FatigueCap.nextStreak` con la muestra nula devuelve 0). Así que **después de una tanda la racha vale 0**, aunque las tres sesiones anteriores superaran 7, y «Entrenar» deja de ofrecer primero la sesión corta hasta que otras tres vuelvan a superarlo (doc. 10 §137). Se decidió al integrar la fase 9 **no tocar el motor** y dejarlo escrito aquí; la alternativa —que una sesión sin informe conserve la racha anterior en vez de cortarla— cambiaría la regla de §6.4 para todas las sesiones sin informe, no solo para estas. El **tope** de fatiga de §6.4 no cambia: sale de los informes recientes, y una sesión sin informe no añade ninguno.
- **Las sesiones que abre una tanda se reconocen**: comparten `session.sittingId` (v11, doc. 03 §2.3), que es lo que hace que el calendario de transferencia y el eje de su gráfico cuenten la tanda como **una** sesión de entrenamiento (doc. 08 §4.1 y §4.3). El adaptativo no la agrupa —cada trozo pasa por el controlador por su cuenta, sin medida—, y un análisis de la fatiga puede separar por esa columna **las sesiones que abrió una tanda**, no todas las que se leyeron en ella. La sesión que se retoma al empezar la tanda —la de la ventana de 30 minutos o la de «Retomar»— se lee encadenada con las siguientes pero **no lleva su `sittingId`**: conserva el suyo, nulo o de otra tanda (`FreeSession.open` la retoma sin pasar por `inSitting`). Con el suyo nulo, un análisis no puede distinguirla de una sesión leída trozo a trozo y cerrada sin cuestionario; con el de otra tanda, la cuenta en aquella.

### 6.8 Leer en páginas (fase 11)

En el lector cómodo (doc. 07 §2.9) hay también **una sesión por trozo**, con el modo `COMFORT`, y lo que le hace al adaptativo y al análisis es **nada, a propósito**: leer en páginas no es una condición de lectura ni una medida.

- **No pasa por el controlador.** Su modo no tiene familia (`ModeFamily.of = null`), así que no hay bucket ni observación; el lector cómodo no pide velocidad (`SuggestedStart`) ni llama a `ApplySessionOutcome`, y el barrido de pendientes la deja fuera (`closedWithoutOutcome` filtra `COMFORT`): sin eso, la vería sin aplicar para siempre en cada vuelta al inicio. No deja ninguna fila en `adaptive_update`, no consume ni anuncia sondeos y no cuenta para los niveles. A diferencia de un trozo leído de corrido (§6.7), tampoco toca la racha de fatiga, porque no llega al controlador. Ni suma al tiempo ni a las palabras entrenadas del perfil. Cada puerta tiene su test, y el de las puertas de SQL corre sobre Room con las sesiones que escribe el lector de verdad (`ComfortSessionGatesTest`).
- **Las seis causas de exclusión del análisis.** Son **una sola regla**, con un solo dueño, para la sesión y para cada paso (`isExcludedFromAnalysis`): (1) no se completó; (2) el timing no fue válido; (3) el texto se extrajo mal; (4) el ahorro de batería bajó el refresco (doc. 10 §106d); (5) **es una lectura en páginas** (G577); y (6) **es una lectura medida de un trozo del que ya se habían leído palabras en páginas antes de empezarla** (G676, decisión del usuario del 17-10-2026).
  - **La quinta** no depende de cómo fue la lectura sino de qué es: una lectura en páginas completa, con el timing válido y el texto bien extraído no tiene WPM objetivo, ni marcapasos, ni preguntas, y la letra y los márgenes los elige quien lee. Ningún plan programa hoy un paso en páginas, así que en los pasos todavía no aparta nada.
  - **La sexta** vale para cualquier modo salvo el cómodo —una lectura libre, un paso de un plan, la prueba de un nivel, la línea base, un experimento, una transferencia—: leída desde la palabra 0, su velocidad y su comprensión llevan dentro lo ya leído a gusto, y no son las de una primera lectura. **«Leído antes»** es un fragmento `COMFORT` con al menos una palabra, de un paso en páginas del mismo trozo —o del mismo texto, si la lectura no tiene trozo—, que terminó no más tarde de lo que empezó la lectura medida, de una sesión cerrada o abierta. Es la única causa que no está en la fila que se cierra: **se deduce al cerrar** de las sesiones que ya están en la base, sin columna nueva ni migración, y se guarda su consecuencia, `excludedFromAnalysis`, donde las otras cinco; así cada puerta que ya lee esa columna —las consultas, el adaptativo, el panel, la tarjeta de retención, las estadísticas, el informe de un experimento y la exportación— la ve sin cambiar. El paquete de investigación vuelve a deducir el motivo (`read_in_pages_before`, doc. 03 §5). Como con las otras cinco, la lectura **sigue siendo entrenamiento** —cuenta en el calendario de transferencia y contamina la línea base—, el barrido la recorre y entra sin observación, que solo mueve la fatiga, la ficha la lista con su comprensión y su trozo cuenta como leído. «Medir» de la ficha lo evita proponiendo un trozo sin empezar (G669, doc. 07 §8.6); la sexta lo cierra para los caminos que eligen el siguiente trozo sin terminar, como «Seguir» o los pasos de una sesión con plan, que pueden caer en uno empezado en páginas.
- **Las sondas releídas** (G596, decisión del usuario): una sonda de retención cuyo trozo se releyó en páginas entre la lectura medida y la respuesta, **dejando palabras leídas antes de responder**, no cuenta en la tarjeta de retención, que lo dice, y `probes.csv` la marca (`reread_in_pages`). Tampoco se guarda nada nuevo: se deduce de las sesiones, con el mismo criterio de «leído» que la sexta causa.
- **Pero cuenta como lectura del libro**: mueve el marcador de «Seguir», deja leídos los trozos que lee enteros (`completed`, o `continuedToEnd` si empezó a mitad) y los manda a la cola del modelo del PC. Cuánto y en cuánto tiempo, en §7.5.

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

**Qué es un carácter** (fijado en la fase 2). Letras y cifras: nada más. No cuentan los guiones ni los signos de dentro de la palabra, así que «teórico-práctico» son 15 caracteres y no 16, y «3-4» son 2 y no 3. Es una definición y no una mejora, y lo que importa es que sea **una sola**: la misma la usan el recuento del texto (`text.charCount`), la del segmento (`text_segment.charCount`, v3) y la de lo presentado en una sesión (`session.charsPresented`). Hasta la fase 2 la sesión sumaba el núcleo de la palabra entero, signos internos incluidos, y el texto solo letras y cifras: mismas palabras, dos unidades, y dividir una por otra no significaba nada. Las filas guardadas antes del cambio están en la unidad vieja (doc. 03 §2.3).

### 7.4 Palabras, WPM y jitter de bloque y de sesión

Cómo se calculan los agregados de `session`, `session_block` y `block_segment` (doc. 03 §2.3–2.4). Salieron de la fase 1 (G1 revisado, G19).

- **Palabras presentadas** (`wordsPresented`): palabras **distintas** que llegaron a verse. Una palabra cuenta cuando se ve el ítem que la empieza —la palabra entera o el primer trozo de una partida—, no una pausa ni un trozo que la siguen. Releer cuesta tiempo pero no suma palabras. Los caracteres y las sílabas de §7.3 se cuentan con las mismas palabras. Al retomar una sesión, lo guardado se repone y solo se suma lo nuevo.
- **WPM real** (`achievedWpm`): palabras presentadas entre tiempo activo medido, sin pausas; en el bloque, con las palabras distintas del bloque.
- **WPM nominal** (`nominalWpm`): la media de los WPM pedidos, ponderada por el tiempo nominal que se presentó con cada uno, repeticiones incluidas. Cada cambio de WPM abre un segmento (§2.3), y cada segmento pesa lo que duran nominalmente sus ítems mostrados. Así releer no rebaja el WPM nominal, que no puede salir del rango de lo pedido. La sesión pondera igual y guarda el peso (`nominalMillis`) para seguir sumando al retomar.
- **Error de timing y jitter** (doc. 02 §2.3): sobre instantes absolutos, `|instante real − instante nominal|` de cada aparición. El p95 es por **rango más cercano**: el valor en la posición `⌈0,95 · n⌉` de los errores ordenados, sin interpolar. El primer ítem de cada tramo no entra: define el origen del tramo, su error es 0 por construcción y, con muchos retrocesos, diluiría el jitter. Cada segmento guarda su error medio y su jitter; el bloque se calcula sobre todas sus apariciones, y la sesión guarda el máximo de sus bloques y es válida solo si lo son todos.

### 7.5 Lo que se cuenta leyendo en páginas (fase 11)

El lector cómodo (doc. 07 §2.9) no presenta palabras a un ritmo, así que no tiene WPM pedido, ni timing, ni jitter. Cada fragmento (`RecordComfortFragment`) guarda:

- **Las palabras de las páginas pasadas con tiempo** (G581). Una página cuenta si estuvo a la vista al menos lo que se tarda en leer sus palabras **a 1.000 por minuto** 🟦, `palabras × 60 / 1.000` segundos; pasarla antes es un salto y no cuenta. Al aterrizar a mitad de página solo cuentan las palabras desde el ancla. Releer no suma: atrás dentro del trozo no resta lo visto ni lo vuelve a contar. Las letras y cifras y las sílabas (§7.3) salen de las mismas palabras.
- **El tiempo activo**, con `System.nanoTime`, sin el segundo plano, la ventana sin foco ni los paneles propios, y **como mucho 10 minutos 🟦 por visita a una página** (G621), para que una página olvidada a la vista no infle nada. Si una página toca dos trozos, su tiempo se reparte entre ellos **por palabras** (G622).
- **WPM pedido 0**, `timingValid` verdadero y ningún ítem, muestra ni evento: nadie pidió un ritmo ni hubo una presentación que pudiera salir mal. Es el criterio del modo 1 sin marcapasos.
- **El WPM real** (`achievedWpm`), palabras entre tiempo activo, como en cualquier fragmento: es un hecho y **no se enseña nunca** (regla 2), porque una lectura en páginas no tiene comprensión medida. Lo exporta el paquete de investigación (P4).

**«quedan aprox. N min del capítulo»** (G608, `ComfortPace`). Es la única cifra de ritmo que se enseña, y es un tiempo por delante, **nunca un WPM**:

```
minutos = ⌈ palabras que quedan del capítulo × tiempo activo / palabras ⌉,   al menos 1
```

con las palabras y el tiempo de los **20 fragmentos en páginas más recientes de este libro**, también los de la sesión abierta, sumados juntos: sus palabras entre su tiempo, no la media de sus ritmos. Un fragmento solo entra si es **creíble**: con palabras, con tiempo y con un ritmo **entre 50 y 1.000 palabras por minuto** 🟦, los dos bordes incluidos. Por debajo, la página se quedó a la vista sin leer; por encima no puede haber ninguno, porque una página pasada más deprisa es un salto y no se guarda. **Sin al menos 600 palabras** 🟦 de fragmentos creíbles no sale nada, porque el ritmo sería el de un par de páginas; tampoco sin nada que leer, porque «aprox. 1 min» de un capítulo terminado sería falso. Las tres cifras son conjeturas 🟦 (doc. 01). La pantalla lo dice con «aprox.» y pasó por el barrido de `honestidad`: una estimación no puede sonar a logro (P1).

---

## 8. Ejercicios de procesamiento y campo visual

Todos usan escalera adaptativa (§6.1) sobre el parámetro relevante, y todos devuelven un **umbral**, no un porcentaje de aciertos. Un umbral es una medida comparable entre sesiones; un porcentaje depende de la dificultad que tocara ese día.

Son **diez**, los ocho de doc. 07 §5 más el campo visual y las columnas, y esta tabla los lista enteros; la de §8.1 añade, para cada uno, su casilla, su punto de partida y qué le fija el nivel, que es lo que el motor implementa. Los dos últimos, la concordancia y la serie dispersa, y los dos niveles del recuento con «¿cuál no salió?», entraron el 21-10-2026 desde Turbo-Speed Reader (§8.2 y §8.3).

| Ejercicio (`DrillType`) | Parámetro de la escalera | Umbral que estima |
|---|---|---|
| Elemento distinto (`ODD_ONE_OUT`), `casa casa CASO casa` | Tiempo de exposición | ms mínimos para 80 % de aciertos |
| Palabra objetivo (`TARGET_DETECTION`) | Tiempo de exposición (la densidad la fija el nivel, §8.1) | ms mínimos |
| Flash de números (`NUMBER_FLASH`) | Cantidad de cifras a exposición fija | Amplitud máxima al 80 % |
| Flash de letras (`LETTER_FLASH`) | Cantidad de letras a exposición fija | Amplitud máxima al 80 % |
| Recuento de repeticiones (`COUNTING`), «¿cuál salió 3 veces?» | Longitud de la serie | Longitud máxima al 80 % |
| Flash de grupo de palabras + recuerdo (`WORD_GROUP_FLASH`) | Nº de palabras a exposición fija | Palabras recordadas al 80 % |
| Campo visual (`VISUAL_FIELD`), detección excéntrica | Excentricidad en grados | Excentricidad máxima al 80 % |
| Columnas (`COLUMN_SWITCH`) | Ritmo del salto (la separación la fija el nivel, §8.1) | Ritmo máximo sostenible, en ms por salto |
| Concordancia (`AGREEMENT`), `los gatos negros` → ¿concuerdan? | Tiempo de exposición (la estructura de la frase la fija el nivel, §8.2) | ms mínimos para 80 % de aciertos |
| Serie dispersa (`SCATTERED_SERIES`), cada elemento en otra casilla → ¿cuál salió dos veces? | Exposición de cada elemento (cuántos y de qué tipo, el nivel, §8.3) | ms por elemento al 80 % |

**Dos aciertos, y cada uno para lo suyo.** Una pasada deja el acierto de **todos** los ensayos que cuentan —los no marcados, de los dos lados en el campo visual— y el de los que además **mueven la escalera**. El primero es el acierto de la pasada: es el que se guarda en `drill_result.accuracy` y el que se enseña. El segundo es el que lee la regla de parada de los niveles (§8.1), porque el 70 % de doc. 07 §4 está calibrado contra una escalera que converge al 80 % por construcción y no contra una media de dos condiciones distintas. En los nueve ejercicios en que todos los ensayos que cuentan mueven la escalera, las dos cifras son la misma; en el campo visual no, y por eso `drill_result` guarda además el recuento de los que la mueven y sus aciertos (`staircaseTrialCount`, `staircaseCorrectCount`), que es lo que hace falta para reconstruir la tasa desde la fila.

**El tiempo de respuesta de un ensayo no es un tiempo de reacción limpio.** Se mide con `nanoTime` desde el fotograma en que terminó la máscara (`drill_trial.responseMillis`), así que lleva dentro el **desfase máscara → pregunta**: el fotograma en que la pantalla sustituye la máscara por el panel de respuesta y lo que el sistema tarde en dibujarlo. Es el mismo procedimiento en todos los ensayos, así que sirve para comparar ensayos entre sí y para detectar una respuesta apresurada, pero **no está medido ni es constante** y no debe leerse como latencia perceptiva. Medirlo pediría marcar el primer fotograma en que se dibuja el panel y guardar ese desfase aparte, en otra columna de `drill_trial`. Lo que sí está acotado es el rato con el diálogo de salir abierto o sin el foco de la ventana, que no cuenta (doc. 07 §4).

**Sobre los grados de excentricidad.** Requieren conocer la distancia ojo-pantalla, que en un móvil es variable. Dos opciones: (a) el usuario la introduce una vez y se le pide que mantenga la postura, con recordatorio antes del ejercicio; (b) si hay cámara frontal y el usuario lo activa, se estima con la distancia interpupilar detectada (ML Kit Face Detection, en el dispositivo). La (b) es más cómoda y menos precisa. Se guarda cuál se usó, y las medidas obtenidas con métodos distintos **no se comparan en el mismo gráfico**.

### 8.1 El motor de la fase 6 (`:engine:drills`)

Kotlin puro, como todos los motores. La pantalla (`:feature:drills`) conduce una pasada y el motor no sabe nada de ella: `DrillPass.nextTrial()` da el ensayo, la pantalla lo presenta con su `TrialRun` en el bucle de `withFrameNanos`, pregunta, y devuelve la respuesta con `submit`; al final, `result()` lo da todo para grabarlo de una vez. Lo que va marcado 🟦 es una conjetura de la fase 6, a medir con el uso.

**El ensayo, en fotogramas enteros.** Un ensayo es una línea temporal más del `PresentationScheduler` de doc. 02 §2.3: la fijación (ítem 0, 500 ms, doc. 07 §4), uno o varios estímulos —el recuento y las columnas presentan una serie— y la máscara (100 ms, doc. 10 §116b), cada fase redondeada a fotogramas con `max(1, redondeo)` y las mitades hacia arriba. A 60, 90, 120 y 144 Hz la fijación son 30, 45, 60 y 72 fotogramas y la máscara 6, 9, 12 y 14 (97,2 ms a 144 Hz). Con duraciones que son múltiplos exactos del periodo la cuantización no añade error. La fijación es un ítem de la línea y no una espera aparte: el primer fotograma, el más irregular, cae en ella. Un umbral de exposición se guarda en fotogramas **y** en milisegundos, porque 150 ms no son un número entero de fotogramas a 90 Hz.

**La comprobación exacta de la exposición** (el criterio de doc. 08 §8: «ningún estímulo que se desvía un fotograma pasa sin quedar marcado»). El `report()` del lector no sirve —su umbral es de 1,5 fotogramas, deja fuera la primera aparición y trabaja sobre instantes—, así que `TrialRun.evaluate()` lee cada aparición por su ítem (`TimingRecorder.itemOf`, nueva en la fase 6) y mide lo que duró entre marcas de fotograma; los fotogramas vistos salen de redondear esa duración al periodo declarado, de modo que el ruido de vsync no los cambia y un fotograma de más o de menos sí. Ese redondeo solo es exacto mientras los fotogramas llegan al periodo declarado: si el display cambia de ritmo a mitad de pasada, tolera medio fotograma —declarado a 60 Hz y yendo a 90, un estímulo de 3 fotogramas (50 ms) se ve 44,4 ms y redondea a 3—, así que cada estímulo tiene que durar además **en tiempo** lo pedido con **1,25 ms** de tolerancia 🟦, más que el peor ruido de vsync que suponen los tests (±1 ms en una duración) y menos de medio fotograma a cualquier refresco de móvil. Un ensayo queda **marcado**, con sus motivos en un orden fijo, si el reloj se detuvo (`PAUSED`), si no llegó al final de la máscara (`INTERRUPTED`), si un estímulo no llegó a verse (`STIMULUS_NOT_SHOWN`), si uno se vio un número de fotogramas distinto del pedido, por uno que sea, o duró en tiempo más de esa tolerancia más o menos de lo pedido (`STIMULUS_DURATION`), o si la máscara se vio menos de lo pedido, en fotogramas o en tiempo (`SHORT_MASK`; más larga no importa). En una serie se compara cada estímulo y no la suma, donde uno de más y otro de menos se compensan. Un fotograma que se pierde con el estímulo ya en pantalla no lo desvía —la pantalla lo sigue enseñando— y no se marca; el que lo enseña o el que lo quita, sí. **Un ensayo marcado no mueve la escalera y se repite con otro estímulo**, así que ningún ensayo que cuenta tuvo una exposición distinta de la pedida: ni en fotogramas ni, más allá de 1,25 ms, en tiempo. Lo que el reloj de fotogramas no ve, esto tampoco: que el compositor pierda su plazo después de que la app entregó el fotograma (doc. 02 §2.3).

**El periodo real** (`drill_result.timingValid`). La comprobación por ensayo cuenta con el periodo declarado y marca las exposiciones que no duran lo pedido en tiempo, que es lo que deja un ritmo con razón no entera (declarado a 60 Hz y yendo a 90, 50 o 48). No ve un ritmo que cuadra —refresco adaptativo, ahorro de batería, el `displayRefreshHz` leído antes de que se aplique el modo pedido—: un estímulo de 3 fotogramas declarados a 60 Hz se ve 6 a 120 Hz y dura lo pedido, así que ningún ensayo se marca y los milisegundos son correctos, pero la rejilla de la escalera —un fotograma declarado por casilla— no es la del display y los fotogramas guardados no son los refrescos que hubo. Ni un desvío más pequeño que la tolerancia (un fotograma declarado a 90 Hz y visto a 96 se separa 0,7 ms). Por eso se toman los intervalos entre fotogramas de todas las fijaciones de la pasada (sin los que cruzan una pausa) y su mediana, que resiste los fotogramas perdidos sueltos, se compara con el periodo declarado: la pasada vale si se separa un **2 %** como mucho 🟦 y hay al menos **20 intervalos** 🟦. El 2 %, porque los modos de refresco entre los que salta un móvil distan un 4 % como poco (48 y 50 Hz), un display de 59,94 Hz declarado a 60 se separa un 0,1 %, y un 2 % en el periodo es 1 ms en un umbral de 50 ms, muy por debajo de un fotograma.

**La escalera** (`DrillStaircase`). La ponderada de Kaernbach de §6.1 para los ocho ejercicios, sobre un valor interno continuo del que se presenta la casilla más cercana: un acierto endurece un paso `s`, un fallo facilita `s·p/(1 − p)`, 4 s con p = 0,80; cada dos reversiones el paso se multiplica por ½ 🟦 hasta un cuarto de casilla 🟦. **Aquí se aparta de §6.1**, que lo multiplica por 0,7: el paso inicial de una exposición son 25 ms, 1,5 fotogramas a 60 Hz y 3,6 a 144, y con ×0,7 no llegaría al cuarto de casilla hasta la reversión 12 a 60 Hz y la 16 a 144 —la última de la pasada—, así que casi todas las reversiones que se promedian caerían con el paso grande; con ×½ llega en la 6 y en la 8. **No se usa una escalera transformada** (3 abajo–1 arriba, que converge al 79,4 %) para los parámetros de pocos valores enteros: con el paso en un cuarto de casilla, un fallo facilita una casilla y cuatro aciertos endurecen una, que se siente igual; converge al 80 % pedido; y la tasa converge sea cual sea la pendiente del observador, porque en cualquier tramo sin tocar los extremos `aciertos·s − fallos·4s` es el desplazamiento neto, acotado. Cada ejercicio mueve **un** parámetro; donde la tabla de arriba pone dos, el otro lo fija el nivel:

| Ejercicio | Escalera sobre (casilla) | Más difícil | Partida y límites 🟦 | El nivel fija 🟦 |
|---|---|---|---|---|
| Elemento distinto | exposición (1 fotograma) | menos | 150 ms; de 1 fotograma a 500 ms | elementos de la fila (4 → 8) y su longitud |
| Palabra objetivo | exposición (1 fotograma) | menos | 200 ms; de 1 fotograma a 600 ms | palabras de la fila, la densidad (4 → 9) |
| Flash de números | cifras (1) | más | 3; de 2 a 12 | la exposición: 150 ms (la de arriba), luego 120, 100 y 80 |
| Flash de letras | letras (1) | más | 3; de 2 a 10 | ídem |
| Recuento | longitud de la serie (1) | más | 5; de 5 a 20 | ms por palabra (400 → 200); los niveles 5 y 6 preguntan «¿cuál no salió?» (§8.3) |
| Flash de grupo | palabras (1) | más | 2; de 1 a 8 | la exposición (500 → 200 ms) |
| Campo visual | excentricidad (0,5°) | más | 1°; de 0,5° a lo que cabe | las zonas A–G de doc. 07 §4 |
| Columnas | ritmo, fotogramas por salto (1) | menos | 300 ms; de 100 a 1 000 ms | separación (0,40 → 0,70 del ancho útil) y guía (1 → 0,25) |
| Concordancia (§8.2) | exposición (1 fotograma) | menos | 300 ms; de 1 fotograma a 800 ms | la estructura de la frase (artículo + sustantivo → sustantivo + adjetivo → los tres → los tres con palabras largas) |
| Serie dispersa (§8.3) | exposición de cada elemento (1 fotograma) | menos | 400 ms; de 1 fotograma a 1.000 ms | qué sale y cuántos (8 cifras → 8 palabras → 10 → 6 pares) y la rejilla |

**El umbral** es la media de las reversiones sin las dos primeras, en las unidades del parámetro, y «sin umbral» si quedan menos de cuatro; en las exposiciones y en el ritmo, también en milisegundos (el de las columnas se enseña en ms por salto, no en WPM: CLAUDE.md, regla 2). **Un umbral contra un extremo de la rejilla se devuelve censurado**, «≤ suelo» o «≥ tope», y no como un número: si en la casilla más difícil se acierta al menos el 80 %, el umbral está ahí o más allá; si en la más fácil no se llega, está del otro lado. Eso se decide con una **prueba binomial unilateral** al 5 % 🟦 sobre los ensayos que cayeron en la casilla —censurado en el extremo difícil si, con una tasa verdadera del 80 %, acertar tanto o más tendría una probabilidad del 5 % o menos: 14 de 14, 21 de 22, 28 de 30—, y con al menos 5 ensayos 🟦 en ella. No con la tasa puntual: los ensayos de un extremo son pocos y llevan dentro los de la aproximación —el recuento y el campo visual C y D empiezan en el suelo—, y con 5 ensayos y una tasa verdadera del 70 % un 4 de 5 sale la mitad de las veces. Con la tasa puntual, en simulación, entre un 17 y un 29 % de las pasadas con el umbral a una casilla de un extremo se declaraban censuradas; con la prueba, menos de un 1 %. El precio es que quien está más allá del extremo no siempre queda censurado: con un umbral dos casillas más allá del tope del campo visual, un tercio de las pasadas; con solo lapsus, más de ocho de cada diez. Las demás dan un número normal, la media de las reversiones, una casilla o casilla y media por dentro del extremo. Un umbral cerca de un extremo que no cumple la prueba es un número normal: la escalera fue y volvió, o se quedó cerca sin pruebas de estar más allá. La pasada para a los **70 ensayos** 🟦 que mueven la escalera (50 en el campo visual, donde los de la izquierda no cuentan; 60 en las columnas, de diez saltos cada uno) o a las **16 reversiones** 🟦 —las dos descartadas y catorce que promediar; con el observador simulado, pasar de 12 a 16 baja la desviación típica del umbral entre un 6 y un 16 % a cambio de unos 12 ensayos, y de 16 a 18 menos de un 5 % por otros 6—, lo que llegue antes, hacia el ensayo 50; o a los **20 ensayos marcados** 🟦, porque un display que no presenta lo pedido no debe repetir ensayos sin fin. El tiempo máximo lo impone la pantalla.

**Convergencia, en simulación** (criterio de doc. 08 §8). Con un observador `P(x) = γ + (1 − γ − λ)·F(x)` —γ = ¼ con cuatro opciones o posiciones, 0 al teclear, 1/C(2n, n) al elegir el grupo exacto; lapsus λ = 0,03— y curvas conjeturadas de un adulto (Weibull sobre los ms, logística sobre las cantidades), cada escalera deja la tasa real a menos de 0,02 del 0,80 en 2.000 ensayos, y en 100 pasadas normales el 90 % da un umbral a menos de un ancho de la zona de transición del verdadero (del 65 % al 90 % de acierto), con la mediana del error del lado fácil y dentro de medio ancho. Que salga del lado fácil es un sesgo conocido de la escalera ponderada —pasa más tiempo donde la curva se aplana hacia el 97 % que donde cae— y el test lo exige: una escalera que convergiera al 75 % dejaría la mediana en cero o del otro lado, y con solo el medio ancho pasaba.

**Niveles** (`DrillLevels`, `DrillLevelRule`). El umbral se mide dentro de un nivel y el nivel cambia la tarea, así que **los umbrales de niveles distintos no se comparan**. Se sube un nivel cuando la última pasada que cuenta en él dejó un umbral que llega al **corte de subida** de su ejercicio 🟦 —el mismo en todos sus niveles, congelado en `DrillConfig.advanceAt`: 70 ms en el elemento distinto, 100 ms en la palabra objetivo, 6,5 cifras, 5,5 letras, 10,5 palabras de la serie, 4 palabras del grupo, 4° en el campo visual, 220 ms por salto en las columnas, 150 ms en la concordancia y 225 ms por elemento en la serie dispersa (§8.2–§8.3)— o censurado en el extremo difícil, porque la escalera pedía más de lo que el nivel permite. El corte de una exposición o de un ritmo se compara en milisegundos, así que no cambia con el refresco. **No es el extremo de la rejilla**: la rejilla está hecha para medir —de un fotograma a medio segundo, de dos a doce cifras— y su extremo difícil no lo alcanza nadie al 80 %; con él como criterio, en simulación no subía de nivel nadie, y los parámetros que la tabla de arriba reparte por niveles no se aplicaban nunca. El corte es algo más difícil que el umbral del adulto conjeturado de los tests: un cuarto más rápido en las exposiciones y el ritmo, y un elemento o un grado más en las cantidades y el campo visual. En simulación, ese adulto lo alcanza en menos del 2 % de las pasadas, y un observador dos casillas mejor que el corte, en más del 75 %: por encima del 90 % en seis ejercicios, y cuatro de cada cinco en las columnas y el campo visual. Para subir, el acierto no entra: con una escalera al 80 % es el 80 % por construcción, y lo que cambia con la práctica es el umbral. No cuentan, ni para subir ni para detener, las pasadas con el timing no válido ni las paradas por marcados: sus exposiciones no fueron las pedidas. «Por debajo del 70 % de forma sostenida» (doc. 07 §4) es **dos pasadas seguidas** en el nivel 🟦 —una puede ser un mal día; tres alargarían la espera sin necesidad—, y ese 70 % se lee en **la tasa de los ensayos que mueven la escalera** y no en el acierto de la pasada: son las dos cifras de §8. Leído en el acierto de la pasada, en el campo visual detenía siempre —tres de cada cuatro ensayos van a la derecha y llevan la escalera al 80 %, y el cuarto va a la izquierda con la atención puesta a la derecha, así que **se conjetura** que se acierta cerca del azar 🟦: con esa conjetura la media queda alrededor del 0,69 🟦 en una pasada que fue exactamente como se esperaba—, y con él nadie habría subido nunca de nivel. El 0,69 es de simulación y no de este lector, y tiene su guarda: en `LevelProgressionTest`, 60 pasadas del nivel 1 con el observador del adulto a la derecha y la izquierda **al azar** dejan el acierto de pasada entre 0,63 y 0,73 y la tasa de la escalera entre 0,78 y 0,88; con el mismo observador a los dos lados —el `Observer` de los tests, que no mira el lado— el acierto de pasada pasa del 0,80, así que lo que detenía era la mezcla y no la tarea. Medir de verdad los dos lados de este lector puede mover la cifra, y es lo que haría falta para revisar el corte. Leído en la tasa de la escalera, una pasada por debajo del 70 % está atascada en su extremo fácil, lejos del corte, y no subiría de todos modos: su efecto es que la pantalla diga que la progresión está detenida, con esa cifra y no con la de la pasada. Sin un solo ensayo que mueva la escalera no hay tasa —«sin medir», no un cero— y la pasada queda fuera de la ventana: no detiene, y tampoco borra la parada que dejaron las dos anteriores, porque la ventana son las dos últimas pasadas **medidas**. Lo que no se midió no pesa en el veredicto en ningún sentido (doc. 00 P1). Nunca se baja solo. Los niveles del campo visual: A, una palabra; B, otra enfrente a la misma excentricidad si cabe; C, además una sobre el punto de fijación; D, grupos de dos palabras de hasta 4 letras con la pregunta por la exterior, que en vertical empieza en unos 4° y deja pocas casillas; E, la línea entera con **un solo** punto de fijación 🟦 —no las «varias fijaciones» del dibujo de doc. 07 §4: el umbral es una excentricidad medida desde un punto—; F, E con 100 ms en vez de 150; G, E con palabras de hasta 4 letras y huecos de medio carácter.

**Los estímulos** (`StimulusGenerator`). Sin `kotlin.random.Random`: `SplitMix64Random` pasó de `:engine:orp` a `:core:model` con su secuencia intacta, y como los `nextInt(until)` y `shuffle` que la biblioteca estándar construye encima pueden cambiar entre versiones de Kotlin, `SeededDraws` los escribe sobre `nextBits`, con un vector fijo en los tests. Cada ensayo sortea con su propia semilla, derivada de la de la pasada y de su índice: el estímulo del ensayo *k* no depende de lo que gastaron los anteriores, y un ensayo marcado que se repite recibe otro índice y otro estímulo. Las palabras entran desde la capa de datos como una lista con su identificador (`wordPoolId`), filtrada a palabras de letras en minúsculas. Desde el 23-10-2026 (G931) la capa de datos deja fuera además lo que no tiene pinta de palabra española 🟦 —letras dobles que el español no escribe, terminaciones que no tiene—, que es la mitad de los nombres y casi todo lo inglés que la lista de subtítulos trae («jessica», «robert», «you»); «brian» o «joe» pasan, porque nada en sus letras los delata. El conjunto cambia de identificador (`…:3-8:v2`) y no de tarea: una pasada con el v1 sigue en la misma serie. Qué enseña cada ejercicio y qué se responde:
- **Elemento distinto**: `casa casa caso casa`; la distinta cambia una vocal por otra vocal o una consonante por otra 🟦, para que siga pareciendo una palabra y no salte por rara. Se responde la posición.
- **Palabra objetivo**: la objetivo se enseña antes, fuera de la línea temporal; la fila lleva distractoras **parecidas** a ella (abajo). Se responde la posición.
- **Números y letras**: cifras sin dos iguales seguidas; consonantes sin las que se confunden en una exposición breve (I, L, O, Q, Ñ, W, Y) ni vocales, que dejarían recordar sílabas 🟦. Se teclean, y se comparan sin espacios y en mayúsculas.
- **Recuento**: una palabra sale tres veces, las otras tres opciones hasta dos, el resto de la serie es relleno que sale una vez, y nunca dos iguales seguidas. «¿Cuál salió tres veces?», con 4 opciones. En «¿cuál no salió?» (§8.3), la que no salió es parecida a una de las vistas.
- **Grupo**: *n* palabras; se eligen las vistas entre 2*n* —cada una con una falsa parecida— y solo acierta el conjunto exacto.
- **Campo visual**: la sonda a la excentricidad de la escalera y la carga del nivel alrededor; 4 opciones cuyas falsas se parecen a la sonda y no están en pantalla.
- **Columnas**: dos columnas de cinco palabras; la guía salta de casilla al ritmo de la escalera y solo la casilla guiada enseña su palabra, con la máscara en las demás 🟦 —si estuvieran todas a la vista, la pregunta del final se respondería de un vistazo a cualquier ritmo—. Al final, «¿cuál de estas apareció?», con 4 opciones parecidas a la vista.

Las opciones de elegir no se repiten y la correcta cae en una posición sorteada. Cada estímulo se describe en una cadena reproducible (`drill_trial.stimulus`) con los números en un formato fijo.

**Las falsas se parecen a la correcta** (23-10-2026, G919; `SimilarWords`). Hasta la versión 1 de los generadores las falsas de una pregunta de elegir solo compartían la longitud de la correcta —«fruta» entre «cielo», «padre» y «playa»—, y el usuario lo vio en la sesión corta: con tres opciones tan distintas, haber visto la «f» bastaba para acertar, y la pregunta medía la primera letra y no la palabra. En una exposición breve, o fuera del centro de la mirada, lo que se percibe de una palabra es su longitud, su primera letra, su última y su silueta —qué letras suben y cuáles bajan—, así que desde la versión 2 las falsas comparten con la correcta todo eso, y lo que queda al azar son las letras de dentro, que es lo que la pregunta mide. Cómo se eligen, con el mismo sorteo con semilla: de la longitud de la correcta, como antes —si no hay bastantes, la horquilla se abre de uno en uno—, y nunca la correcta, lo que está en pantalla ni una palabra que sea la correcta sin tildes («esta» para «está», «ano» para «año»), porque a esa distancia una marca de un píxel no se ve; **por peldaños, y las tres falsas del mismo peldaño** —las que empiezan y acaban como la correcta, su *marco*; si no hay bastantes, las que empiezan igual; si no, las que acaban igual; si no, cualquiera de la longitud—, porque con dos del marco y una que no, la que no está delataría la correcta por eliminación; y dentro del peldaño, **las de silueta más parecida**, ordenadas por cuántas letras suben, bajan o se quedan en el cuerpo igual que en la correcta —suben las astas (`b d f h k l t`) y las letras con tilde, diéresis o virgulilla; bajan `g j p q y` 🟦—, sorteando las tres entre las seis mejores 🟦 y no las tres mejores a secas: así la correcta no es la única opción que se parece a todas las demás, que se adivinaría sin haber visto nada, y la misma palabra no lleva siempre las mismas falsas. Sobre la lista de P7 de 3 a 8 letras, el marco da tres o más falsas en cuatro de cada cinco palabras de 5 a 8 letras y en poco más de la mitad de las de 4; las de 3 casi siempre bajan al peldaño de la primera letra. Vale para las cinco preguntas que sortean falsas: el campo visual, las columnas, el flash de grupo, la fila de la palabra objetivo y «¿cuál no salió?»; el recuento de las tres veces y la serie dispersa preguntan por palabras que salieron, y no cambian. **Es otra tarea**, más difícil, y por eso `generatorVersion` sube a **2** (`DrillConfig.GENERATOR_VERSION`) y una pasada de la 1 de esos cinco **no se compara** con una de la 2: `DrillConfig.sameStimuliAs` sabe qué ejercicios cambiaron en cada versión (`StimulusGenerator.stimuliChangedAt`; en el recuento, solo los niveles de «¿cuál no salió?»), y `DrillProgress.series` deja fuera de la serie del resumen, de la tendencia de las estadísticas y de la tarjeta del panel las pasadas hechas con otros estímulos, que la tarjeta cuenta con su motivo (G923); las del elemento distinto, los flashes, el recuento de las tres veces, la concordancia y la serie dispersa no cambiaron, y sus umbrales de la 1 siguen en su serie. El nivel alcanzado no se toca: nunca se baja solo. Los cortes de subida 🟦 **no se han recalibrado** para la tarea nueva: con falsas parecidas los umbrales serán más altos, el observador simulado de los tests no mira las opciones, y lo que los corregirá son los umbrales de verdad de este lector.

**La geometría del campo visual** (doc. 10 §115 y §117b). θ → `d · tan θ` milímetros → píxeles con la densidad **física** (`xdpi / 25,4`), no con los dp; la excentricidad va del punto de fijación al centro de la palabra, que se coloca con el ancho de la «m» por carácter para que dos palabras no se pisen. El punto de fijación va al 35 % del ancho 🟦. El tope a cada lado es la excentricidad que deja media palabra —la más larga del nivel— y el margen dentro de la superficie, ajustada hacia dentro a la rejilla: la escalera no pasa del de la derecha, y la pantalla dice cuántos grados caben antes de empezar. En un móvil de 65 mm de ancho a 35 cm, con palabras de 6 letras, caben unos 5,5° a la derecha y 2,3° a la izquierda. **Tres de cada cuatro ensayos van a la derecha** 🟦, uno por tanda de cuatro en un sitio sorteado; los de la izquierda van a la misma excentricidad o a la mayor que cabe, y **no mueven la escalera**, que es la de la derecha: son otra condición. `drill_result.eccentricityDeg` guarda el tope de la derecha; en las columnas, la separación entre ellas en grados.

**El calentamiento** (`WarmupScript`, doc. 10 §120 b+d y §121d): seguimiento suave de un punto (la mitad del tiempo 🟦), foco lejos y cerca alternando cada 6 s (un 30 % 🟦) y parpadeo consciente, 1 s con los ojos cerrados de cada 4 (el resto 🟦); 2 minutos en la sesión completa y 1 en la corta. El punto dibuja una figura de Lissajous de 8 × 6 s 🟦 que empieza en el centro y no salta nunca, a unos 10 °/s como mucho, por debajo de lo que el seguimiento suave sigue sin sacadas. Es una función pura del tiempo de los fotogramas, sin asignar memoria en cada uno, y no mide nada.

**Lo que se guarda.** `DrillConfig` es el JSON estable de `drill_result.configJson`: el ejercicio y su nivel, lo que fija el nivel, la escalera, la fijación y la máscara, el objetivo, la tolerancia del periodo, la proporción de ensayos a la izquierda, la geometría con la distancia ojo-pantalla, el corte de subida y `generatorVersion`, la versión de los sorteos y los generadores —la semilla y el `wordPoolId` solo reproducen los estímulos con los mismos algoritmos y alfabetos, y quien cambie uno la sube—. El resultado de una pasada lleva todos los campos de `drill_result` y de `drill_trial` que salen del motor; el identificador, la sesión y el paso, el refresco en Hz, el método de la distancia y las fechas los pone quien graba. El motor distingue el umbral censurado de uno normal; que llegue así a la base de datos depende del esquema v7.

### 8.2 La concordancia (`AGREEMENT`)

Especificada e implementada el 21-10-2026 a partir de los ejercicios EPM de Turbo-Speed Reader, el programa de Campayo (`docs/campayo-turbo-speed-reader.md`) 🟨: una frase de dos o tres palabras y la decisión de si concuerdan en género y número. Es el único ejercicio de procesamiento que trabaja sobre la gramática y no solo sobre la percepción o la memoria, y por eso entra. Lo que va marcado 🟦 es una conjetura de esta especificación. **Implementado y sin usar**: pasa los tests del motor y de la pantalla, y nadie lo ha hecho todavía con un móvil delante.

**Qué se aparta del original, y por qué.** EPM mide el **tiempo de respuesta**, con la frase a la vista unos cientos de milisegundos, y suma 2 s por cada fallo. Aquí no, por tres razones: el tiempo de respuesta lleva dentro el desfase máscara → pregunta, que no está medido (§8), así que no es una medida; sumar un castigo fijo mezcla dos escalas en un número que no significa nada; y los demás ejercicios devuelven un umbral (§8), así que este también. Lo que se mide es **la exposición mínima con la que se decide bien la concordancia el 80 % de las veces**. El tiempo de respuesta se guarda en `drill_trial.responseMillis`, como en todos, y no entra en el umbral. Tampoco hay calificativos («Excelente», «Tortuga»): el resumen es el de los demás ejercicios (doc. 07 §4).

**El ensayo.** La secuencia de doc. 07 §4 —fijación de 500 ms, estímulo, máscara de 100 ms, pregunta—, con el **punto de fijación en el centro**: aquí no hay excentricidad que medir. La frase se coloca como las filas de los demás ejercicios, centrada y con la letra de los estímulos (20 sp, fija, doc. 07 §4); con las longitudes del léxico cabe en un renglón en un móvil de pie, y si una pantalla más estrecha no la deja caber, se parte en dos como cualquier fila 🟦 en vez de impedir la pasada. La máscara es el rayado sobre el sitio de cada palabra. La pregunta es «¿Concuerdan en género y número?» con dos botones, **«Sí»** a la izquierda y **«No»** a la derecha, siempre en ese orden 🟦: con dos opciones fijas, sortear su sitio solo añade errores de mano. Se guardan como `yes` y `no` (`AgreementAnswer`), sin depender del idioma.

**La escalera.** La de §8.1 sin cambios —Kaernbach al 80 %, paso inicial de 25 ms, ½ cada dos reversiones hasta un cuarto de casilla, umbral con la media de las reversiones sin las dos primeras, censura por la prueba binomial, parada a los 70 ensayos, a las 16 reversiones o a los 20 marcados—, sobre la exposición en fotogramas: **300 ms de partida, de 1 fotograma a 800 ms** 🟦. La partida es más alta que la del elemento distinto (150 ms) porque hay que leer dos o tres palabras y no comparar formas; el tope, porque a 800 ms la frase se lee con calma en cualquier nivel. Una sola escalera por pasada: concordantes y discordantes la mueven igual.

**El azar es ½, no ¼.** Con dos respuestas, el observador simulado es `P(x) = ½ + (½ − λ)·F(x)`. La escalera al 80 % sigue convergiendo —el objetivo queda al 60 % del tramo útil de la curva, y no al 73 % de los ejercicios de cuatro opciones—, y la prueba de censura no cambia, porque compara con el 80 % y no con el azar. **Comprobado en simulación** (`ConvergenceTest`, a 60 y a 120 Hz): la tasa real a menos de 0,02 del 0,80 en 2.000 ensayos y el 90 % de 100 pasadas a menos de un ancho de la zona de transición, la misma exigencia que los demás.

**Mitad y mitad.** En cada tanda de cuatro ensayos, **dos concuerdan y dos no**, en un orden que la pasada sortea con su semilla y el número de la tanda 🟦. Así responder siempre «sí» da un 50 % y no arrastra la escalera. Un ensayo marcado se repite con el índice siguiente, que puede ser del otro tipo: esa tanda queda descompensada en uno, y la siguiente vuelve a estar equilibrada. El resumen enseña, además del acierto de la pasada, el acierto **en las que concuerdan y en las que no**, por separado: quien dice «sí» cuando duda acierta mucho las primeras y poco las segundas, y eso no lo dice el umbral.

**Qué fija el nivel** (el umbral de un nivel no se compara con el de otro, §8.1). Cuatro niveles 🟦, los tres de EPM y uno más:
1. **artículo + sustantivo** (`los gatos`);
2. **sustantivo + adjetivo** (`gatos negros`);
3. **artículo + sustantivo + adjetivo** (`los gatos negros`);
4. **los tres, con sustantivo y adjetivo de 7 a 10 letras** (`las ventanas abiertas`): la misma decisión con más letras en la misma exposición.

El **corte de subida** es **150 ms** 🟦 en los cuatro, con la regla de §8.1: un cuarto más rápido que el umbral del adulto conjeturado, que aquí es de 200 ms 🟦 para la frase con máscara —ni medido ni de la literatura: es el número con que se calibra la simulación—. En `LevelProgressionTest` ese adulto no llega al corte en más de 5 pasadas de 100, y un observador dos fotogramas mejor que el corte llega en 70 o más. La regla de parada y la de no bajar nunca solo son las de §8.1: aquí todos los ensayos que cuentan mueven la escalera, así que el acierto de la pasada y la tasa de la escalera son la misma cifra.

**Las palabras.** No salen de la lista de frecuencias de P7, que no dice ni el género ni el número, ni de deducirlos por la terminación —es lo que hace el original, que necesita una lista de excepciones y aun así clasifica mal—, sino de un **léxico de concordancia** escrito a mano (`AgreementLexicon`, en `:engine:drills`), con su identificador, `concordancia-es:v1`, que va en `drill_result.wordPoolId`, y cada forma con su género y su número **explícitos**: los ocho artículos (`el la los las un una unos unas`), 148 sustantivos (71 masculinos y 77 femeninos) con sus dos números y 44 adjetivos, 28 con sus cuatro formas y 16 invariables en género con sus dos (`verde verdes`, `azul azules`). El singular de cada palabra está entre las 5.000 formas más frecuentes de P7 y todas sus formas están en la lista, comprobado al escribirlo; los plurales femeninos de muchos adjetivos no llegan a las 5.000, y exigirlo dejaba el léxico en la mitad 🟦. Los sustantivos acaban en *-o* y son masculinos o en *-a* y son femeninos; su otro género, cuando existe, es otra palabra (`gato` → `gata`), así que la discordancia de género se hace en el artículo o en el adjetivo. Se **excluyen** 🟦:
- los sustantivos femeninos con *a* tónica (`el agua`), que llevan artículo masculino en singular;
- los de género ambiguo o doble (`el/la mar`) y los comunes de persona (`el/la testigo`);
- los invariables en número (`crisis`, `lunes`);
- los que llevan el género **contrario a su terminación** (`mano`, `mapa`, `foto`, `día`, `problema`): con ellos el umbral mediría saber las excepciones y no la velocidad, y a 50 ms quien decide por la terminación fallaría ahí sin haber leído peor;
- las palabras que son también una forma verbal corriente o una preposición (`vino`, `cuenta`, `juego`, `bajo`, `limpio`), que se leerían de otra manera.

Los adjetivos son de los que valen igual para una persona que para una cosa (colores, tamaño, estado): la frase tiene que poder concordar sin ser rara. Que una combinación concreta resulte extraña (`el pájaro importante`) no se controla. Un test recorre el léxico: ninguna forma repetida, cada sustantivo con sus dos números y un solo género, cada adjetivo variable con sus cuatro formas, la terminación de cada sustantivo y ninguna de las excluidas.

**El estímulo.** Primero se sortea una frase **que concuerda**, con las palabras que pide el nivel en el mismo género y número —el sustantivo manda, y el adjetivo invariable en género vale con los dos—. Si el ensayo es discordante, se cambia **una sola palabra** por su forma con **un solo rasgo** distinto: se sortea entre los cambios que existen y que dejan el sustantivo y el adjetivo dentro de las longitudes del nivel (`señoras` → `señora` se sale del nivel 4). Así la discordante es siempre de palabras que existen y difiere de una correcta en una o dos letras (`los gatos negro`, `la gatos`), no en una construcción rara que salte a la vista. La etiqueta la comprueba **la misma función de concordancia** con que la comprueban los tests, sobre los rasgos del léxico, y el generador falla si la frase no tiene la que se pidió. En `drill_trial.stimulus` va la frase y, si es discordante, qué palabra y qué rasgo se cambió: `phrase=los gatos negro;agrees=false;changed=2:NUMBER`.

**Lo que se guarda.** Lo de los demás (§8.1). `generatorVersion` no sube: el generador nuevo no cambia los sorteos de los otros ejercicios, y el vector fijo de `GeneratorsTest` lo comprueba con los de siempre intactos. `AGREEMENT` va **al final** de `DrillType`: Room guarda el enum por su nombre y no hace falta migración, pero lo que lo leyera por su `ordinal` se movería (G433).

**La advertencia, y la hipótesis de la app.** Como los demás de procesamiento, lleva la de doc. 01 §2.6, 🟩: *la mejora en estos ejercicios puede ser específica de la tarea: lo habitual es mejorar en lo que se entrena y no en tareas distintas (Simons et al., 2016)*. Y aquí hay una razón más para sospecharlo, que la introducción y el resumen dicen como 🟦: **decidir si una frase concuerda no es leer**. Al leer, la concordancia se procesa sin decidir nada sobre ella, y un umbral más bajo puede salir de aprender a mirar las terminaciones y no de entender más deprisa. La hipótesis de la app es la de los demás, 🟦: que el umbral y la velocidad sostenible mejoren juntos; si el umbral baja y la velocidad sostenible no sube, el ejercicio se está entrenando a sí mismo, y el panel lo dice (doc. 07 §8).

### 8.3 «¿Cuál no salió?» y la serie dispersa (`SCATTERED_SERIES`)

Implementados el 21-10-2026 a partir de otros dos ejercicios de Turbo-Speed Reader 🟨: la pregunta por el que falta, que va en sus EO2–EO4 y EVM1–4, y la serie que sale en sitios distintos de la pantalla (EO2–EO4). **Implementados y sin usar**, como la concordancia.

**«¿Cuál no salió?» es un nivel del recuento, no un ejercicio.** El recuento gana dos niveles, el **5** y el **6**, con `CountingLevel.asksAbsent`: la serie son palabras distintas que salen una vez cada una —sin repetir no hay dos iguales seguidas—, y se pregunta cuál de cuatro no salió, entre tres que salieron y una que no, parecida a una de las vistas (§8.1, G919; hasta la versión 2 de los generadores, solo de su longitud). 300 ms por palabra en el 5 y 200 en el 6 🟦. Van **detrás** de los cuatro de siempre para que los umbrales ya guardados de los niveles 1–4 sigan siendo comparables con los que vengan; quien ya había llegado al corte del nivel 4 sube al 5 en su próxima pasada que cuente. La escalera, el suelo de 5 palabras y el corte de 10,5 son los del recuento; el corte no se ha calibrado para esta pregunta, y es la misma conjetura con otra tarea 🟦. El campo nuevo va al final de `CountingLevel` y con su valor por defecto: un `configJson` guardado antes se lee como la pregunta de las tres veces, que es lo que era. La descripción del estímulo solo cambia en estos niveles (`series=…;asks=absent`).

**La serie dispersa** (`SCATTERED_SERIES`, al final de `DrillType`). Tras el punto en el centro, una serie de elementos, uno tras otro, cada uno en una casilla sorteada de una rejilla que ocupa la superficie entre los márgenes y **nunca en la del anterior**, para que cada elemento pida llevar la vista a otro sitio; la pantalla lo pone en el centro de su casilla. Un valor sale dos veces, nunca seguidas, y los demás una; «¿Cuál salió 2 veces?» con 4 opciones: el repetido y tres de los que salieron una vez (no hay falsas que parecer: las cuatro salieron). La máscara raya todas las casillas con el tamaño del elemento más ancho. La escalera mueve la **exposición de cada elemento**, en fotogramas: **400 ms de partida, de 1 fotograma a 1.000 ms** 🟦 —con 600 de partida las reversiones contadas caían aún en la bajada, y en simulación un observador mejor que el corte subía de nivel en 59 pasadas de 100, por debajo de las 70 que se exigen a todos—. El **corte de subida** es **225 ms** 🟦, un cuarto más rápido que el adulto conjeturado de 300 ms por elemento, con la misma comprobación de `LevelProgressionTest`, y la convergencia es la de `ConvergenceTest`, a 60 y a 120 Hz. El umbral se enseña en milisegundos, como las demás exposiciones. Los cuatro niveles 🟦, como EO2, EO3 y EO4:

| Nivel | Elementos | Qué es cada uno | Rejilla |
|---|---|---|---|
| 1 | 8 | una cifra | 3 × 4 |
| 2 | 8 | una palabra de 3–6 letras | 3 × 4 |
| 3 | 10 | una palabra de 3–6 letras | 3 × 4 |
| 4 | 6 | dos palabras de 3–5 letras a la vez; la repetida sale en dos pares distintos y las opciones son palabras sueltas | 2 × 5 |

En `drill_trial.stimulus` va la rejilla y cada elemento con su casilla: `grid=3x4;items=0@2,8@7,…`. Lleva la advertencia de doc. 01 §2.6 y la hipótesis de la app como los demás de procesamiento, y su origen como 🟨. **No mide la velocidad de los movimientos oculares**: mide con qué exposición por elemento se recuerda cuál se repitió cuando cada uno sale en otro sitio, y nada en la app dice otra cosa.
---

## 9. Fuerza (fase 12): qué es una rep, una serie, un descanso, una carga y una duda

Escrito con la capa A de la fase 12 (16-10-2026), que trae el motor, `:engine:strength`: Kotlin puro, como todos, y sin nada de red ni de cámara. Las reglas de aquí las aplica **la tableta** sobre lo que el detector del PC le da; el detector es de la capa C y su protocolo, de doc. 02 §8. Lo marcado 🟦 es una cifra puesta a mano para arrancar (doc. 01 §2.20), que se revisa con las diez sesiones del criterio de la fase (doc. 08 §8). Las decisiones, en doc. 09 §20.

**Quién decide qué** (doc. 09 G780). El PC **solo detecta**: reps con sus instantes y sus atributos, lecturas de los discos y posturas, cada una con su confianza. La tableta cierra las series por la pausa, decide qué es dudoso con sus umbrales congelados, calcula la carga desde las lecturas y pide los clips por el intervalo de cada serie. Así cada regla tiene un solo dueño, y la sesión congela los números que de verdad decidieron su resultado (doc. 03 §7.3). Las mismas reglas valen para el directo y para la pasada del fichero: el detector es uno y sus entradas, dos.

**El reloj** (G776). Todo instante de una sesión es del vídeo: el `presentationTimeUs` del fotograma menos el del primero de la grabación, en microsegundos. Nunca la hora de llegada por la red, que depende de la Wi-Fi y no de lo que se hizo.

### 9.1 Las definiciones

- **Rep.** Un ciclo de la barra —banca, sentadilla— o del cuerpo —dominadas— con tres instantes: inicio, **giro** (abajo en banca y sentadilla, arriba en dominadas) y fin. **Toda rep cuenta** (doc. 10 §211): una parcial o una fallida es una rep con sus marcas en falso. Sus marcas son `bottomReached` y `topReached` (doc. 03 §7.2), y una rep es **completa** con las dos en verdadero. Lo que el plano frontal no deja medir es «sin medir», nunca adivinado. El tempo sale de los tres instantes: bajada del inicio al giro y subida del giro al fin, al revés en dominadas.
- **Serie** (`SetSegmentation`). Reps consecutivas cuya pausa —del fin de una al inicio de la siguiente— es **menor** que la pausa congelada (15 s 🟦); una igual o mayor la cierra. Las reps se ordenan por su inicio y ninguna se pierde ni se repite; dos que se solapan dan una pausa negativa, que no cierra nada. Por construcción, una serie solo se sabe cerrada **cuando la pausa ya ha pasado**: el pitido de fin de serie llega con ese retraso, y la pantalla lo dice.
- **Descanso** (`Rests`). Del fin de la última rep de una serie al inicio de la primera de la **siguiente**. Cambiar discos y salir del plano están dentro. Dos series que se solapan no son dos series y se rechazan; dos que se tocan tienen un descanso de 0.
- **Carga.** `barra + 2 × la suma de un lado`, con los dos lados de la misma suma: es **siempre simétrica** (doc. 10 §205). La barra sola es la barra. Las dominadas no se leen: su carga es el peso corporal vigente (§9.5).
- **Duda.** Un valor del detector cuya confianza queda por debajo de su umbral —uno por detector: ejercicio y reps, 0,80 🟦, y carga, 0,95 🟦 desde la capa C2a (G777, §9.9)—, o uno que el usuario abre para corregirlo o confirmarlo. Se pregunta en el descanso siguiente (doc. 10 §209).
- **Sin confirmar**: lo dudoso que nadie contestó. No entra en ningún total ni gráfico, y **deja incompleto** lo que lo habría contado. **Sin medir** (la carga): no se pudo leer ni confirmar; la serie cuenta sus reps, y el tonelaje dice «incompleto».

### 9.2 Lo dudoso

**El ejercicio** (`ExerciseVerdicts`, G787). Cada rep trae el ejercicio que el detector reconoce por la postura, con su confianza. La serie se lo queda por **voto ponderado**: gana el de mayor suma de confianzas, y la confianza de la serie es esa suma entre **todas** sus reps, así que una rep sin ejercicio, o de otro, la rebaja. Con empate arriba no gana ninguno —elegirlo por el orden del enum sería inventarlo—. Dudoso: sin ejercicio, con empate o por debajo del umbral. Un cambio de ejercicio a mitad no parte la serie: eso lo dice la pausa.

**Las reps** (`RepCountVerdicts`, G788). La confianza del número es la de su rep **menos segura**, y es dudoso en cuanto una queda por debajo del umbral: contar es todo o nada, y el criterio de la fase se mide en reps mal contadas. Lo que no ve: una rep que el detector no detectó no deja ninguna confianza que mirar.

**La carga** (`LoadRules`, `LoadForSet`; G789, G790). La lectura de una serie es la **última** entre el final de la anterior y el inicio de su primera rep, con los dos extremos incluidos: la barra se lee quieta en los soportes, y entre series el usuario recarga dentro del encuadre. Una lectura da cada lado de dentro afuera, su confianza y si la tarjeta de referencia de los colores estaba a la vista —un campo de la lectura por color que el motor trae desde la capa A y el protocolo desde la B: con el grosor (`method`) el PC lo manda siempre en `false` y la tableta no lo mira—; desde la capa C2a, además, **cómo se leyó** (`method`: `thickness_v1`, por el grosor del canto de cada pila; sin él, la lectura por color de los guiones de antes), hasta tres **alternativas** simétricas con su probabilidad y su **`previous`**: la confianza del PC en que los discos son los de su lectura anterior (§9.9). Se da por buena solo si no falla **ninguna** regla, y si falla alguna se dan **todas** sus razones, porque la pregunta del descanso dice por qué:

| Razón | Cuándo |
|---|---|
| `NO_READING` | No hubo ninguna lectura en la ventana de la serie |
| `SIDE_UNREADABLE` | Un lado, o los dos, no se pudo leer |
| `ASYMMETRIC` | Los dos lados se leyeron y **no suman lo mismo**: por las sumas y no por las listas, porque {15, 10} y {20, 5} son la misma carga (capa C2a) |
| `NOT_IN_INVENTORY` | Un peso que no está en el inventario, o más discos de un peso en un lado de los que caben: `count / 2` |
| `TOO_MANY_DISCS` | Un lado con más discos de los que da todo el inventario por lado: `Σ count / 2`, cuatro con el del usuario. Llega siempre con la anterior |
| `OUTER_HEAVIER` | Un disco más pesado fuera de uno más ligero: se cargan de mayor a menor |
| `CARD_NOT_VISIBLE` | La tarjeta de referencia no estaba en el encuadre, y sin ella el color no se calibra con la luz de ese momento. **Solo en la lectura por color** (sin `method`): la de por el grosor no la mira |
| `LOW_CONFIDENCE` | La confianza de la lectura, por debajo del umbral de la carga |
| `CONTRADICTS_PREVIOUS` | El PC dijo, con una confianza en el umbral, que los discos no habían cambiado desde la serie de barra anterior, y lo que lee —o, si la lectura es dudosa, ni lo leído ni sus alternativas— no es la carga de esa serie. No la pone `LoadRules`, sino `SetJudge` (§9.9) |

**Ningún tope fijo de discos**: el «cuatro por lado» sale del inventario congelado —cuatro pesos, dos de cada—, y con otro inventario es otro número. Una lectura dudosa **propone** lo leído cuando se puede decir algo —los dos lados iguales, o el único legible— y nada con los dos lados distintos o ninguno legible. Si nadie la confirma, la carga de la serie es «sin medir». El motor no mide los discos —eso es del detector— ni comprueba que la barra estuviera quieta.

**El tope de preguntas** (`DoubtBudget`, G792). Las dudas de una sesión se preguntan en los descansos en el orden en que salen, hasta el tope congelado (3 🟦); las que pasan se preguntan al terminar, y con más dudas que el tope la sesión es «poco fiable», y se dice (`strength_session.unreliable`). Preguntar sin tope convertiría cada descanso en un formulario.

### 9.3 La pasada definitiva

Si el directo tuvo huecos, la tableta sube la grabación entera y su análisis **sustituye** al provisional (G771). Lo que el usuario confirmó en los descansos se conserva si su serie vuelve a encontrarse en el mismo instante del vídeo, con una tolerancia (2 s 🟦); si no, se vuelve a preguntar al terminar, enlazando la pregunta anterior. **La reconciliación** (`Reconciliation`, G793) empareja las series por su inicio, de la pareja más cercana a la más lejana, cada serie una sola vez y solo dentro de la tolerancia, que incluye su extremo; con dos parejas igual de cercanas, primero la de la serie provisional anterior. No compara el ejercicio ni las reps, que son justo lo que la pasada puede haber corregido. Una duda se casa a través de la serie por la que pregunta.

### 9.4 Los totales

**Ninguno se guarda**: se derivan cada vez de las series y de las reps (`StrengthTotals`, G770, G791). Y **ninguno es parcial**: un número menor se leería como un día más flojo, y no lo fue (P1).

- **Qué cuenta.** Una serie con ejercicio y sin que el ejercicio ni el número de reps estén «sin confirmar». Una serie con la carga sin medir cuenta sus reps igual. **«No era una serie»** —el usuario corrigió el ejercicio a ninguno— no cuenta en nada, no deja nada incompleto y no corta ningún descanso; una **sin clasificar** sí es una serie, de ejercicio desconocido.
- **El tonelaje** de una sesión, o de un ejercicio en ella: `Σ carga × reps`, con el peso corporal vigente en las dominadas. Tiene cuatro respuestas: **completo**, solo con la sesión definitiva y todo lo que podía contar contado y con su carga; **incompleto**, con cuántas series faltan —sin confirmar, sin carga o sin peso corporal vigente—, y siempre que la sesión sea provisional, aunque no falte ninguna, porque su registro aún puede cambiar; **sin analizar**, una provisional sin series todavía, que no es «nada»; y **sin series**, una definitiva sin ninguna que cuente, que no es un tonelaje de 0. Con un ejercicio pedido, entran también las series cuyo ejercicio no se sabe, porque podrían ser de ese.
- **La mejor serie**: la de más carga entre las que cuentan, tienen la carga conocida y alguna rep; con la misma, la de más reps; con las mismas, la primera de su sesión. Una serie con la carga sin medir no puede ser la mejor, porque no se sabe; una de 0 reps tampoco, porque no levantó nada (G841).
- **El descanso medio**: la media de los descansos entre series **adyacentes** de una misma sesión que cuentan las dos y son del mismo ejercicio. El que va de la banca a la sentadilla no es el descanso de ninguna de las dos, y una serie sin confirmar en medio **corta** la pareja, porque podría ser otra serie del mismo ejercicio.
- **Las completas**: cuántas reps tienen las dos marcas en verdadero, solo si todas las reps tienen las dos marcas medidas y son tantas como dice la serie. De cinco reps con una sin medir no se dice «4 completas», ni de una serie corregida de 5 a 6 con las marcas de 5.

### 9.5 El peso corporal y el 1RM

**El peso corporal vigente** (`BodyWeights`, G773): de los pesos apuntados, el más cercano al **inicio** de la sesión, antes o después, si está a `bodyWeightValidityDays` días o menos (7 🟦); a igual distancia, el anterior, que es lo que ya se sabía al empezar. Así apuntarlo al terminar de entrenar vale para esa sesión. Sin ninguno en el plazo, la carga de las dominadas dice «sin introducir» y su tonelaje no se calcula. No se promedia ni se interpola.

**El 1RM estimado** (`OneRepMax`, G774): lo que una fórmula dice que se levantaría una vez con la carga y las reps de una serie. Es una **estimación 🟦 y nunca una medida**: se enseña siempre como «estimado» y con su fórmula, que la sesión congela. `epley_v1`: con 1 rep, la propia carga; de 2 a 12, `carga × (1 + reps / 30)`; fuera de 1–12, nada, porque no se extrapola. Una fórmula que el motor no conoce no estima: un número inventado se leería como una estimación.

### 9.6 Lo que el motor no hace, y cómo está probado

No lee vídeo, no detecta poses ni mide discos, no sabe de red ni de pantallas, y no guarda nada: recibe observaciones y registros, y devuelve veredictos. Tampoco cuenta el descanso que corre en la pantalla grande, que es de la tableta con `nanoTime` desde el instante del vídeo en que se cerró la serie (regla 4).

Sus tests son de JVM, con `kotest-property` para las invariantes —al partir en series ninguna rep se pierde ni se repite, y da lo mismo el orden en que lleguen; cualquier fallo añadido a una lectura buena la vuelve dudosa, con su razón entre las que da; la reconciliación no casa dos veces la misma serie ni deja sin casar una pareja que se pudiera casar; una sesión provisional nunca da un tonelaje— y filas a mano para cada razón de duda y cada caso frontera. Al cerrar la capa A: **115 tests** y el **100 %** de sus líneas cubiertas (`koverVerify` pide el 85 %).

### 9.7 La serie en vivo (capa D, 17-10-2026)

Tres piezas más, con las que la tableta decide **mientras se graba** (G815). Las mismas reglas de arriba, aplicadas según llegan las cosas.

**Cerrar las series según llegan las reps** (`LiveSegmenter`). El PC manda cada rep cuando ve su final, en orden de inicio, y cada cierto tiempo **una promesa** (`progress` X): ya no mandará ninguna rep que empiece antes de X (doc. 02 §8.8). Con ella, una serie se cierra **en cuanto se puede saber**: cuando X deja atrás la pausa congelada desde el final de su última rep, o cuando llega la rep que abre la siguiente. La propiedad que lo sostiene, comprobada con `kotest-property`: con cualquier orden de llegada que cumpla la promesa, las series que salen son **exactamente** las de `SetSegmentation` con todas las reps juntas, y una serie que ya salió no cambia nunca. Una rep que rompe la promesa —empieza antes que la anterior o antes del último `progress`— no entra en ninguna serie y se cuenta: meterla cambiaría una serie que ya se preguntó. Uno por sesión y no por conexión: una reconexión sigue con la serie abierta.

**Juzgar una serie al cerrarla** (`SetJudge`). Compone §9.2 con los umbrales, la barra y el inventario congelados, y da la fila y sus dudas **en el orden en que se preguntan: ejercicio, reps, carga**, porque la carga depende del ejercicio. Un voto sin ganador no propone nada (nunca «no era una serie», que solo lo dice el usuario); unas dominadas llevan el peso corporal, sin lectura y sin duda; y la ventana de la lectura empieza al final de la última serie que **sí** lo era. Lo dudoso entra ya en la fila como «sin confirmar» —o «sin medir», la carga—, con lo que se leyó al lado.

**Aplicar una respuesta** (`AnswerRules`), con **la misma regla** en el descanso, al terminar y al corregir una serie sin que se pregunte: confirmar o corregir sale de comparar la respuesta con lo detectado, las dos en su forma canónica. Pasar unas dominadas a una barra lee la carga (y si sale dudosa, abre una duda nueva); pasar a dominadas la deja en el peso corporal y vuelve inútil (`MOOT`) la duda de la carga; «no era una serie» deja la serie sin ejercicio, corregida, y vuelve inútiles sus otras dudas. **Una respuesta solo cambia su serie** —y, desde la capa C2a, la de la carga también su tramo arrastrado, y la del ejercicio que cambia si es de barra lo vuelve a juzgar (§9.9)—: que una pase a «no era una serie» agranda la ventana de la lectura de la siguiente, y esa carga no se vuelve a juzgar si no es del tramo.

Con ellas, `:engine:strength` tiene **163 tests** y el **100 %** de sus líneas cubiertas.

### 9.8 El panel, el registro y los colores (capa E, 17-10-2026)

**El panel** (`StrengthPanel`, G823), por ejercicio y en las últimas 8 semanas 🟦, con la zona horaria del usuario para decir qué es «un día»:

- **Fuera siempre** las sesiones del PC de pega: su analizador es `replay/…`, y lo que mandan es un guion.
- **La mejor serie de cada día, el 1RM estimado, el descanso medio y la duración media salen solo de sesiones definitivas**; **el tonelaje por sesión**, de todas, con sus cuatro respuestas (§9.4): una provisional es «incompleto». Un ejercicio **sale** en una sesión si tiene alguna serie suya con el ejercicio sabido, cuente o no (G841): una sesión con todas las reps sin confirmar sale como «incompleto», no desaparece; si no salió, no hay tonelaje suyo en esa sesión, que no es lo mismo que «incompleto».
- La carga de las dominadas es el peso corporal vigente **de cada sesión** (§9.5), sobre todos los pesos apuntados; por eso `StrengthTotals.bestSet` recibe el peso por serie, y `meanRestMicros`, el ejercicio.
- El 1RM, con la fórmula congelada de la sesión de la mejor serie del periodo y con esa serie al lado; nada fuera de 1–12 reps.

**El registro de una sesión** (`SessionLog`): las series en orden, agrupadas por ejercicio consecutivo —una «no era una serie» no parte el grupo—, cada una con sus valores y orígenes, cómo se contestó cada duda, el **tempo** de cada rep (bajada del inicio al giro y subida del giro al fin; en dominadas, al revés, así que solo con el ejercicio seguro o contestado) y el descanso que la sigue, que una «no era una serie» ni tiene ni corta. Lo que resume sus reps —el tempo medio, la velocidad media si todas la tienen y la sesión congeló el diámetro del disco de 20 kg, que es su escala (G841), y «N completas»— sale **solo si sus reps son la serie**: su número seguro o contestado y una rep guardada por cada una. De una corregida de 5 a 6 con las reps de 5 no se puede decir cómo fueron sus 6. De una carga «sin medir» dice solo lo que se puede leer en `discsRead` —un lado ilegible, dos lados distintos—, nunca una razón que no se guardó.

**Los colores de los discos** (`DiscColors`): para cada pareja, la distancia ΔE2000 en CIELAB con la luz de la foto y con la luz atenuada a un cuarto 🟦 (escalada en lineal y contra el mismo blanco, como cae la tarde), con un umbral de 15 🟦 en las dos. Es una ayuda para elegir el papel de cada disco, no una garantía: lo que vale es lo que lea el detector. **Sin uso desde la capa C2a** (doc. 09 G853): la carga se lee por el grosor, y la pantalla de los discos ya no hace fotos ni compara colores; `DiscColors` y `Cielab` se quedan con sus tests hasta que se retiren. Lo que la sustituye en esa pantalla es `DiscWidths` (§9.9).

Con todo, `:engine:strength` tiene **194 tests** y el **100 %** de sus líneas cubiertas.

### 9.9 La carga por el grosor: «los mismos discos», el arrastre y el tramo (capa C2a, 21-10-2026)

El PC lee la carga por el **ancho del canto** de cada pila de discos, con el diámetro común como regla (doc. 02 §8, `pc/fuerza/protocol.md` §3.4), y sin calibrar no separa con garantías cargas vecinas. Lo que sí es fiable desde el primer día es lo diferencial: que **la pila no ha cambiado**. Así que el PC dice dos cosas aparte —la carga más probable con sus alternativas, y «estos son los mismos discos que en mi lectura anterior» con su confianza— y **la tableta decide** (G780): lee lo que puede, arrastra lo que no cambió y pregunta lo demás (doc. 09 G853, G854).

**El umbral de la carga pasa a 0,95 🟦** (`StrengthPreferences`, campo 15 de `strength_settings.pb`, doc. 03 §7.5): la confianza del PC es una probabilidad, y con 0,80 una de cada cinco «seguras» en el umbral podría estar mal. El mismo umbral vale para arrastrar (abajo): las dos son probabilidades del mismo detector de que la carga dada sea la buena.

**El camino de «los mismos discos»** (`LoadCarry`). De la lectura de una serie hacia atrás por sus `previous`, hasta la primera lectura de antes del inicio de una serie dada; vale el **producto** de sus confianzas, y nada si se corta —un `previous` nulo o uno que nombra una lectura que la tableta no tiene—. Un toque de la pila da 0,40 🟦, por debajo de cualquier umbral posible: un toque nunca certifica nada.

**Se puede arrastrar** de `P`, la serie de barra anterior (`LoadRuns.previousBarSet`: unas dominadas o lo que no era una serie en medio se saltan), si llega al umbral **la probabilidad de que la carga de `P` sea la de esta serie** (`SetJudge`, doc. 09 G875): la de la carga de la **raíz** del tramo —`P`, o su raíz (`LoadRuns.rootOf`) si `P` es a su vez arrastrada— por el camino desde la lectura hasta antes del inicio de esa raíz, **con todos sus saltos**. La de la raíz es la confianza de su lectura si la leyó el detector, y 1 si su carga es del usuario o todavía no tiene —por confirmar o sin medir—, porque será la que diga él. Entre dos series cada salto vale como mucho 0,99, así que **una racha larga de arrastradas acaba preguntándose**: medida salto a salto, como se escribió primero, seguía arrastrando aunque su probabilidad acumulada ya no llegara al umbral.

**La tabla** (`SetJudge.judgeBarLoad`), con el veredicto `V` de la lectura propia y `P`, la serie de barra anterior:

| Lectura | ¿Se puede arrastrar? | Resultado |
|---|---|---|
| Sin `P` | — | Solo `V`, como siempre |
| Leída | No | `DETECTED` |
| Leída | Sí, y `P` sin carga o con la misma | `DETECTED`: manda la lectura propia |
| Leída | Sí, y `P` con otra carga | Dudosa, `CONTRADICTS_PREVIOUS`, proponiendo lo leído |
| Dudosa | Sí, y la puerta pasa | **`CARRIED`**, sin pregunta: la carga de `P` (nula si `P` está por confirmar o sin medir) |
| Dudosa | Sí, y la puerta no pasa | Dudosa, con sus razones y `CONTRADICTS_PREVIOUS` |
| Dudosa, o sin lectura | No | Dudosa, como siempre |

**La puerta**: si la lectura es por el grosor, lee algún lado y `P` tiene carga, esa carga tiene que ser lo que propone la lectura o una de sus alternativas, en gramos. Así el PC no puede certificar «los mismos discos» que su propia medida descarta. Una `CARRIED` guarda en `detectedLoadKg` lo que propuso su lectura propia y en `loadConfidence` **esa probabilidad** —la de la raíz por el camino—, no la de la lectura. Toda duda de la carga lleva sus **pistas** (`LoadHints`, solo en memoria como las razones): las alternativas del PC en kg y la carga y el número de `P`, para los botones de «también posible» y «como en la serie N». Sin ellas —tras la pasada del fichero o con la sesión leída de la base—, los botones de siempre.

**El tramo** (`LoadRuns.followers`, `AnswerRules`). Las series de barra que siguen a una mientras sean `CARRIED` son su tramo. **Una respuesta de la carga pasa al tramo**: toman la carga respondida —«sin medir» las deja sin número— y **siguen siendo `CARRIED`**, porque el usuario no las vio. Confirmar una `CARRIED` tampoco le cambia el origen: si pasara a `CONFIRMED`, el tramo se cortaría ahí, y «Están bien» seguido de «Corregir» la raíz dejaría las de detrás con la carga vieja. Corregirla la deja `CORRECTED`, y «sin medir», `UNMEASURED`, las dos **sin confianza** —la que tenía era la del arrastre, y la de su lectura no se guardó (doc. 09 G879)—, y su tramo toma lo respondido. **Con las lecturas en memoria**, además, una respuesta de la carga **vuelve a juzgar las series de barra de detrás** (G876), como en `SetJudge.judge` y en orden: la siguiente y, detrás, las que dependen de ella, mientras las haya decidido el detector —leídas o arrastradas— y cambien; se para en la primera cuyo origen ya no es del detector —`CONFIRMED`, `CORRECTED` o `UNMEASURED`, que ya pregunta— y en la primera que no cambia. Una arrastrada confirmada con «Están bien» sigue siendo `CARRIED` y se vuelve a juzgar, a propósito: así le llega la corrección de su raíz. Una serie juzgada con su anterior por confirmar no buscó la contradicción ni pasó la puerta, y una arrastrada no puede tomar una carga que su propia lectura descarta; las que salen dudosas abren su duda. Una respuesta **del ejercicio** que cambia si una serie es de barra —a dominadas, a «no era una serie», o de dominadas a barra— **vuelve a juzgar su tramo**, en orden y con la anterior que le quede: con las lecturas pueden volver a salir arrastradas. **Sin las lecturas** —en el registro, o tras morir el proceso— no se puede volver a leer nada (G880): una respuesta de la carga pasa al tramo tal cual, y una del ejercicio deja su tramo «sin medir», sin confianza, **con lo que leyó el PC tal como estaba** (`discsRead`, `detectedLoadKg`) y una duda `NO_READING` que lo propone; la carga que el usuario hubiera confirmado en una de ellas no se conserva, porque venía de una raíz que ya no es de barra o, si lo que pasa a barra son unas dominadas de en medio, de una cadena que ahora pasa por esa serie, y sin lecturas no se puede volver a juzgar. La serie y lo que cambia con ella se escriben juntos (`StrengthLiveStore.updateSets`, en una transacción). Así, normalmente, **se pregunta una vez por cambio de discos** y nunca por serie —las excepciones son una racha larga de arrastradas, cuya cadena baja del umbral (G875), y una arrastrada cuya lectura descarta la carga respondida (G876)—: en el descanso de una `CARRIED` sin carga se vuelve a enseñar la duda de su raíz si se puso en un descanso —la misma fila, sin gastar tope—, rotulada con el número de la raíz y los de las series que tomarán la respuesta («Series 1 y 2», G882). **La pasada del fichero** aplica lo contestado en el orden en que se contestó en toda la sesión (`answeredAt`), cada respuesta en cuanto su serie está cerrada y detrás de todo lo anterior (G877): «Están bien» sobre una arrastrada y después «Corregir» su raíz no es lo mismo al revés, y aplicadas serie a serie la confirmación vieja deshacía la corrección.

**Lo que no es igual en los dos órdenes** (y se sabe). Contestar la raíz al cerrar cada serie —como la pasada— o al final —como el directo— da las mismas cargas finales, también con lecturas seguras y con la puerta, porque la respuesta vuelve a juzgar lo de detrás (G876); la propiedad de `AnswerRulesTest` lo comprueba con sesiones de dos a cuatro series. **Salvo en una racha más larga**: una serie leída con 0,97 es raíz con 0,97, y a los tres saltos (0,97 × 0,99³ ≈ 0,94) ya no llega al umbral y se pregunta; si el usuario contesta antes esa raíz, como en la pasada, vale 1 y a los mismos saltos sí llega. El directo pregunta una de más, que es lo prudente, y contestar después no deshace una pregunta ya hecha.

**«Las cargas de hoy»** (`LiveCore.confirmLoads`, `AnswerStrengthDoubt.confirmLoads`): «Están bien» deja una duda **del usuario** `CONFIRMED` por serie con carga detectada o arrastrada, sin duda de la carga pendiente y sin confirmar ya con esa carga —dos toques, una fila—, fuera del tope. Funciona igual desde «Sesión terminada» que desde el registro. Lo que afirmaba el detector de una `CARRIED`, al abrir su duda, es **su carga** —«lo de la raíz»—, no lo que propuso su lectura.

**El criterio 1 de la fase** (`LoadAudit`; doc. 08 §8): «ninguna carga mal leída entre las que el detector dio por seguras». De cada serie de barra, **lo que afirmó el detector** —el `detected` de la primera duda de la carga del usuario contestada, o su carga si es `DETECTED` o `CARRIED`—; **segura**, sin ninguna duda de la carga del detector que no sea `MOOT` y con algo afirmado (una `CARRIED` sin carga no afirma nada); **revisada**, segura y con una respuesta del usuario que deja carga; **mal**, revisada y con una carga final distinta de la afirmada, en gramos. «Están bien» y después «Corregir» la misma serie cuenta como mal. **Una que acaba `CARRIED`** afirmó «los discos de su raíz»: su carga final se compara con la de la raíz, no con el `detected` de su duda (G878). Lo que le llega de corregir la raíz no es un error suyo —si la raíz era segura y estaba mal, se cuenta en la raíz, una vez—, y así la cuenta no depende del orden en que se tocaron «Están bien» y «Corregir». La calcula el registro de cada sesión (`SessionLog.loadAudit`), que no la enseña en una sesión del modo de prueba (G883), y el diccionario del paquete la escribe sobre los CSV, con las sesiones que entran.

**`DiscWidths`**: una cuenta con las medidas del usuario, no una garantía, para la pantalla de los discos: qué le falta al PC —diámetro, diámetros distintos, grosores— con la misma regla que el PC (solo los pesos con dos o más), y qué parejas de cargas ocupan casi lo mismo en la barra (ancho nominal `Σ grosor + 0,5 mm × huecos` 🟦, tolerancia 10 mm 🟦). Con los tres inventarios de ejemplo, 50/60 y 80/90 kg.

**Lo que no se congela, y se dice** (regla 6, doc. 03 §7.3): estas reglas de juicio —la tarjeta solo sin `method`, `ASYMMETRIC` por sumas, el arrastre, la puerta, el tramo— no van en ninguna columna. El juicio de la carga de una serie es el de la app que la escribió; `cfg_loadRulesId`, para la v2 si la C2 lo pide.

### 9.10 Colgado por las manos, y una sentadilla solo con los pies plantados (las dos primeras sesiones reales, 22-10-2026)

Las dos primeras sesiones de verdad —34 s con cuatro dominadas; 11 min con 25 sentadillas en cuatro series y ocho dominadas en tres, una de ellas un colgado quieto de 16 s—, grabadas con la tableta **en el suelo mirando hacia arriba** y las sentadillas **de espaldas**, enseñaron dos cosas del detector de la C1 que ninguna figura sintética ni los 50 vídeos de Mendeley podían enseñar, porque las dos dependen de un rack y de un encuadre concretos. El detector encontró **las 25 sentadillas**, cada una con su fondo en el instante que es, y además **ocho que no lo eran**: sacar la barra del rack y dar los pasos atrás, devolverla, una rep partida en dos; y de las **ocho dominadas no vio ninguna**. Las cifras del antes y el después, en doc. 09 §20.

**Colgado también se está con las manos en la barra.** La C1 solo veía colgado a quien tiene los tobillos `pullup_feet_lift` torsos por encima del suelo asentado (§9.8, G886). En un rack bajo, con la cámara en el suelo, los pies cuelgan a ras del borde de la imagen: están a la misma altura en la imagen colgado que de pie, y la condición no se cumple nunca. La segunda forma de verlo, `MotionAnalyzer._hands_on_the_bar`, es un estado con dos reglas distintas para entrar y para salir:

- **Se agarra** cuando las muñecas llevan `hang_wrist_still_seconds` (1 s 🟦) sin moverse más de `hang_wrist_still` torsos (0,1 🟦), en x ni en y, **y** están al menos `hang_wrists_above` torsos (0,5 🟦, la misma cifra que impide asentar el suelo colgado) por encima de los hombros.
- **Se mantiene** mientras las muñecas no se muevan más de `hang_wrist_release` torsos (0,3 🟦), aunque la altura deje de cumplirse —arriba de la dominada, con la barbilla sobre la barra, los hombros se quedan a 0,2 torsos de las manos— y aunque el vaivén pase del umbral de agarrar: con la altura exigida en cada fotograma, el ciclo se partía arriba y no salía ninguna rep (lo encontró el primer test); y con un solo umbral, el vaivén de los puntos de las muñecas con la cámara baja, de hasta 0,1 torsos de un fotograma a otro, «soltaba» la barra arriba de cada dominada y a mitad del colgado, y la primera y la última de las cuatro de la sesión de 34 s se perdían (lo enseñó la traza de esa sesión). El vaivén se mide sin el 10 por ciento de cada punta.
- **Se suelta** cuando el último punto de las muñecas se aleja más que eso de la mediana del último segundo —una mano que suelta la barra baja medio torso o más—, **y en el acto**: medido con el vaivén recortado tardaba un fotograma, y en ese fotograma los hombros ya caían, así que la última dominada de cada serie acababa en el suelo (lo cazaron los tests sintéticos). Un punto que se va lejos un fotograma suelta y vuelve a agarrar al siguiente, porque la ventana sigue quieta. Se olvida tumbado. El segundo de quietud para agarrar deja fuera el **salto a la barra**, en el que las muñecas suben con el cuerpo. **Un fotograma sin postura o sin muñecas no la suelta**: no dice nada de las manos; el estado dura lo que la ventana, 1 s, y en cuanto vuelven se mira si están lejos (`MotionAnalyzer._hands_unseen`). La gráfica perdió la postura dos fotogramas arriba de la primera dominada de la sesión de 34 s, las manos se olvidaban, la bajada se quedaba sin señal y la rep se perdía.

`colgado = pies en el aire ∨ manos en la barra`; con él, la etiqueta `PULL_UP` y su señal (los hombros, hacia arriba); sin él, la de `SQUAT` y la suya (la cadera). Quien reposa de pie con las manos quietas en una barra que le queda por encima de la cabeza entra en el estado: su señal es plana y no da ninguna rep.

**Una sentadilla se hace con los pies plantados.** Un ciclo de la cadera —bajar y subir— es también lo que pasa al sacar la barra del rack (meterse debajo, levantarla, andar hacia atrás), al devolverla y al aterrizar de la barra de dominadas. Al cerrar un ciclo de `SQUAT`, `MotionAnalyzer._feet_moved` mira los tobillos de sus fotogramas, con tres cuidados que enseñaron los datos, no la teoría:

- **Hasta que la cadera vuelve a su nivel de salida** tras el giro, y no hasta el final del ciclo: el final del ciclo se alarga mientras la persona se va andando —la cadera sigue «volviendo» en la imagen—, y con los pasos de después dentro de la ventana se perdían sentadillas buenas: la última de una serie seguida de ir a dejar la barra o de girarse (tres de los 50 vídeos de Mendeley). Al nivel de salida la cadera no siempre vuelve —la última sentadilla de `subject_015` acaba abriendo los pies, y de pie con los pies abiertos la cadera queda más baja que al empezar—, y esa se pierde; **se probó cortar antes**, en cuanto la cadera ha deshecho la mitad de la bajada (`return_fraction`), y no la recuperaba (abre los pies antes de la mitad de la subida), readmitía dos dips de quien se recoloca al entrar al encuadre y tiraba otra (`subject_017`): se queda el corte en el nivel de salida.
- **Sin orden**: el pie de más abajo, el de más arriba, el de más a la izquierda y el de más a la derecha, fotograma a fotograma, cada uno sin el 10 por ciento de cada punta. De espaldas, el modelo cambia izquierda y derecha de un fotograma a otro, y «cada tobillo por su lado» recorría una zancada sin que nadie se moviera.
- **Un tobillo a menos de `frame_edge` del borde de la imagen** (3 % 🟦) **no se sabe dónde está**: el pie sale del encuadre y el modelo pone el punto en el borde, o en cualquier sitio. No cuenta; y solo se juzga con los dos tobillos vistos y dentro en al menos la mitad de los fotogramas. En las dos primeras sesiones reales, con la cámara en el suelo, los tobillos estaban en el borde en casi todos los fotogramas y recorrían más de dos torsos en sentadillas perfectas: la primera forma de la regla tiraba las 25. Con la guarda, se abstiene; con la cámara a la altura de la cadera, los pies se ven y la regla actúa.

Si alguno de esos cuatro extremos recorrió más de `squat_feet_still` torsos (0,2 🟦), el ciclo se consume pero no da rep. Un paso mueve el pie medio torso o más; el vaivén de los puntos y un talón que se levanta, menos de la mitad del umbral. Sin tobillos que cuenten no se sabe, y la rep cuenta: P1 también va de no quitar lo que no se puede negar.

**Lo que no resuelven**, y queda para la calibración con más sesiones:
- Con los pies cortados por el borde de la imagen, la regla de los pies se abstiene: sacar la barra, devolverla y el aterrizaje al soltarse de la barra siguen pareciendo sentadillas. Con la cámara a la altura de la cadera los pies se ven, y son pies que se mueven.
- **La cuarta dominada de la sesión de 34 s**, que se suelta de la barra a mitad de la bajada, sigue sin contar, y no por las manos: la unidad de todas las señales es la mediana de 3 s de la medida del torso (`scale_window_seconds`), y con la cámara en el suelo esa medida cambia de 205 a 395 px **dentro de esa rep** —la cadera se acerca a la cámara al bajar—, así que la señal de los hombros ve la bajada hecha al 41 % cuando lo estaba al 74 %, y el ciclo no «vuelve» antes de que las manos suelten. La candidata es medir cada rep con la escala de su inicio; se decide con la tercera sesión, con la cámara a la altura de la cadera, donde el torso no cambia así (las seis dominadas de la sesión larga, con el mismo encuadre, sí salieron).
- Una sentadilla hecha **mientras otra persona cruza por delante de la cámara** (`subject_022` de Mendeley, a los 13 s) la tira la regla de los pies, porque la gráfica sigue a quien pasa y sus pies andan. Quien graba solo no lo sufre, y no se arregla aquí.
- Una rep partida en dos por un tirón a mitad de la bajada (confianza 0,35) es del contador (§9.7), no de estas reglas: su confianza ya la hace dudosa.
- Las confianzas, de 0,40 a 0,65 en las 25 sentadillas bien contadas, están sin calibrar frente al umbral de 0,80: hasta que se calibren, la tableta pregunta por casi todas las series. Es lo que la C2 tiene que hacer con las sesiones que vengan, no lo que estas dos reglas arreglan.

**Cómo está probado**: con figuras sintéticas —las dominadas con los pies fuera del encuadre, con los pies a ras de suelo abajo, con los puntos bailando y con la persona perdida dos fotogramas arriba; la salida andando con la barra, que no da rep, y las cinco sentadillas de después, que sí; el salto a la barra y la bajada, que siguen sin contar; un colgado quieto de cinco segundos, que no asienta el suelo— y, sin ajustar ninguna cifra a ellos, con los 50 vídeos de Mendeley y las dos grabaciones del usuario, que se reanalizaron con el detector nuevo y el viejo (doc. 09 §20). Cambian el `thresholdsHash` y la versión del servicio (0.2.0), así que el id del analizador cambia y el PC vuelve a analizar solo las grabaciones que la tableta conserva (`protocol.md` §2.5).

### 9.11 La técnica como medida: el recorrido, la velocidad de la subida y las dos marcas (la C2, segunda entrega, 22-10-2026)

El registro de cada rep tenía desde la capa A cuatro campos que el detector dejaba a null —`bottomReached`, `topReached`, `meanConcentricVelocityCmPerS` y `rangeOfMotionCm` (doc. 03 §7.2)—, y el usuario decidió el 16-10-2026 que la V1 registra la técnica **como medida** (doc. 10 §2052) y nunca la juzga (doc. 00 §4): se dice lo que se midió de cada rep y «sin medir» en lo demás. Desde esta entrega el PC los rellena con lo que el plano frontal deja ver, y la tableta los enseña por rep y por serie (doc. 07 §11.12). Las decisiones, G914–G918 en doc. 09 §20; las cifras, 🟦 todas, en doc. 01 §2.20 y en `DetectorSettings`.

**La escala** (G914). Un recorrido en centímetros necesita saber cuánto mide un píxel, y lo único de tamaño conocido en el encuadre es el disco de 20 kg, cuyo diámetro el usuario mide una vez («Discos y peso corporal») y viaja en la cabecera `LFZ1`. El lector de los discos (§9.9) ya localiza las pilas de la barra en los soportes y mide su altura en píxeles, que es ese diámetro: `DiscReader.mm_per_px` da `diámetro / altura` de la barra en uso —la última que se confirmó, se agarró o se sacó— tal como se encontró en los soportes. Sin un disco de 20 kg con su diámetro, o sin una barra vista en los soportes, no hay escala y los dos campos van a null: **sin disco a la vista, nada**; un diámetro supuesto —el de fábrica con el que el lector busca pilas— daría centímetros supuestos. Es la misma condición con la que la tableta enseña una velocidad (`SessionLog`, la escala congelada en la sesión), así que el PC y la tableta callan juntos. **Lo que la escala no sabe**: es la del plano de los soportes, y quien saca la barra y da dos pasos atrás está más cerca de la cámara, así que sus píxeles son más grandes y los centímetros salen algo largos; y la barra de dominadas está a otra distancia que el rack. Es un sesgo de encuadre que la tercera sesión del usuario, con la cámara a la altura de la cadera, tiene que medir antes de dar los centímetros por buenos —la candidata, si hace falta, es corregir la escala por el tamaño del torso entre el agarre en los soportes y la rep—; hasta entonces el analizador sigue siendo `uncalibrated/`.

**El recorrido y la subida** (G915). De cada rep, en la **mediana de los tres fotogramas** alrededor de cada uno de sus instantes (`mark_frames`, uno a cada lado, para que un punto perdido no decida): el recorrido es lo que la señal de la rep —la cadera en la sentadilla, las muñecas en la banca, los hombros en las dominadas (§9.7)— se aleja del inicio al giro, en píxeles sin escalar y después en centímetros con la escala, con un decimal; y la velocidad media de la subida es lo que la señal vuelve del giro al fin —en las dominadas, la ida: del inicio al giro— entre lo que tarda. Se mide entre los instantes de la rep, los mismos del tempo, así que el recorrido se queda algo por debajo de la amplitud real: el inicio y el fin están dentro de la banda del reposo (`start_band`, 0,05 torsos), la misma que define cuándo empieza y acaba la rep, y las figuras sintéticas lo dan entre el 4 y el 6 por ciento por debajo. Una rep sin escala no tiene centímetros; una sin una subida que durase algo, tampoco velocidad.

**Las marcas** (G916), solo si el ejercicio de la rep por el voto es el de su señal; si no, null:
- **Sentadilla, arriba**: al final de la rep la cadera ha vuelto a menos de `squat_top_band` torsos (0,1 🟦, con la escala del inicio de la rep) de su nivel de salida, el de pie de antes de bajar. Es «la cadera vuelve a su altura de pie»: un bloqueo que se queda a medias la deja más baja. **Abajo, null**: la cadera bajo la rodilla no se ve de frente.
- **Banca, arriba**: los brazos extendidos al final, cuando la distancia del hombro a la muñeca es al menos `arm_straight_ratio` (0,95 🟦) de la suma de los dos tramos (hombro–codo y codo–muñeca); un brazo recto da 1 desde cualquier punto de vista, y uno doblado menos, salvo que se doble hacia la cámara. **Abajo, null**: la barra al pecho no se ve de frente.
- **Dominadas, arriba**: en el giro, la nariz por encima de la línea de las muñecas (`pullup_nose_margin`, 0 🟦: a su altura ya vale, que con la barbilla sobre la barra se cumple). **Abajo**: los brazos extendidos al final, con la misma vara que la banca.

Las marcas no dicen «bien» ni «mal»: dicen si la cadera volvió, si los brazos se extendieron, si la nariz pasó. Lo que eso signifique lo lee el usuario sobre el clip (doc. 00 §4).

**La tableta** (G917). `SessionLog` da cada rep con su tempo y, con la escala congelada, su velocidad y su recorrido; y de cada serie la media del recorrido —con las reglas de la velocidad: todas las reps con él y las reps siendo la serie— y cuántas reps llegaron arriba y cuántas abajo, si todas tienen esa marca medida. «N completas» sigue pidiendo las dos marcas en todas, así que en banca y sentadilla no se da nunca, y en su lugar se dice «arriba 5 de 5» y «abajo sin medir». El registro despliega las reps de una serie una a una (doc. 07 §11.12). Ningún dato nuevo se guarda: los cuatro campos existían desde la v1 de `strength.db` (doc. 03 §7.2), y lo demás se deriva.

**Lo que no resuelve**, y queda para la tercera sesión: la escala del plano de los soportes (arriba); los umbrales de las tres marcas, puestos a ojo sobre figuras sintéticas; el cambio de la medida del torso dentro de una rep con la cámara en el suelo (G913), que afecta igual a la banda de la sentadilla, medida en torsos del inicio de la rep; y **el nivel de salida de la primera sentadilla de cada serie**: en las dos sesiones el usuario sale del rack con los pies juntos y abre la postura en la primera rep, y con los pies abiertos la cadera queda 0,18–0,25 torsos más baja que al salir, así que esa rep sale «arriba no» sin que falte ningún bloqueo (G918). La marca mide lo que dice —la vuelta al nivel de salida de esa rep—; si el nivel debe ser el reposo asentado entre reps es una decisión para la tercera sesión, no un arreglo. Con las dos primeras sesiones, grabadas sin el diámetro de los discos, no salió ningún centímetro; lo que sí salieron son las marcas, y están en doc. 09 §20 (G918).

**Cómo está probado**: con figuras sintéticas —el recorrido y la velocidad de las tres figuras con una escala conocida, y nada sin ella; una sentadilla que vuelve 0,3 torsos por debajo de donde salió, que no llega arriba, y la siguiente desde ahí, que sí; una banca que acaba con los codos fuera; una dominada corta, con la nariz bajo las muñecas, y otra que acaba con los codos doblados; la escala del lector sobre la escena sintética, y la tubería poniendo en centímetros las reps con un lector de pega—, y con las dos grabaciones del usuario reanalizadas por el servicio instalado (doc. 09 §20), que enseñaron el único defecto que las figuras no podían: la ventana de la mediana de cada instante medía un fotograma justo, y los fotogramas de la cámara van a 66,6–66,8 ms, así que el vecino se quedaba fuera a ratos y una marca se decidía por un fotograma y medio; la ventana mide ahora `mark_frames + 0,5` fotogramas. Cambian el `thresholdsHash` y la versión del servicio (0.3.0, y 0.3.1 con esa ventana), así que el PC volvió a analizar solo las grabaciones que la tableta conserva (`protocol.md` §2.5).
