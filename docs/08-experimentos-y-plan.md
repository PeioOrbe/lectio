# 08 — Experimentos, transferencia, eye tracking, tests y plan por fases

---

## 1. Por qué esta parte no es opcional

El punto 35 del encargo pide que la app responda a preguntas como *"¿RSVP me funciona mejor que la lectura normal?"*. Eso no se contesta mirando un gráfico: se contesta con un diseño experimental. Con N=1 no hay estadística de grupo, pero sí hay un buen diseño intra-sujeto, y la diferencia entre "tengo una impresión" y "tengo un resultado" está entera ahí.

Los tres enemigos de un experimento N=1, y lo que hace la app contra cada uno:

| Enemigo | Cómo se cuela | Defensa |
|---|---|---|
| **Aprendizaje** | Mejoras en la condición B porque va después de A, no porque B sea mejor | Contrapeso ABBA; alternancia; orden aleatorizado con semilla guardada |
| **Diferencias de material** | La condición B tocó textos más fáciles | Asignación aleatoria de textos equiparados por `difficultyScore`; ítems de calidad A |
| **Expectativa** | El usuario cree en el ORP y se esfuerza más | Preregistro de la predicción; modo ciego cuando es posible; medir también las sesiones "que no cuentan" |

---

## 2. Preregistro

Antes de la primera sesión de cualquier experimento hay que rellenar, y queda bloqueado:

```
┌───────────────────────────────────────┐
│  Nuevo experimento                    │
├───────────────────────────────────────┤
│  Nombre     ¿Me sirve el ORP?         │
│                                       │
│  Hipótesis                            │
│  ┌───────────────────────────────────┐│
│  │ Con ORP activo obtendré una       ││
│  │ velocidad efectiva mayor que sin  ││
│  │ ORP, al mismo WPM nominal.        ││
│  └───────────────────────────────────┘│
│                                       │
│  Predicción concreta                  │
│  ┌───────────────────────────────────┐│
│  │ Diferencia ≥ 20 WPM efectivos a   ││
│  │ favor de ORP ON.                  ││
│  └───────────────────────────────────┘│
│                                       │
│  Diseño      ABBA contrapesado        │
│  Sesiones    12 por condición         │
│  Género      Divulgación              │
│                                       │
│  ⚠ Una vez empieces no podrás cambiar │
│    la hipótesis ni la predicción.     │
│                       [ Empezar ]     │
└───────────────────────────────────────┘
```

Esto es un preregistro casero y es la única defensa realista contra el "ya me lo imaginaba" retrospectivo, que es la forma más eficaz de que un experimento N=1 no sirva para nada.

---

## 3. Los cinco experimentos base

Vienen preconfigurados, con su hipótesis sugerida y la predicción que se deriva del documento 01.

| | Experimento | Condiciones | Predicción a partir de la literatura |
|---|---|---|---|
| **A** | Lectura convencional (línea base) | Solo modo 1 | Referencia. 200–260 WPM con 85–90 % |
| **B** | RSVP vs. convencional | Modo 2 vs. modo 1, mismo WPM objetivo | **Sin ventaja de RSVP, o desventaja en comprensión literal** (Benedetto et al., 2015) |
| **C** | ORP ON vs. OFF dentro de RSVP | Modo 3 vs. modo 2 | **Sin diferencia clara**; posible ventaja pequeña en palabras largas |
| **D** | Grupos vs. palabra a palabra | Modo 4 vs. modo 2, mismo WPM nominal | Abierta. Es la apuesta más interesante del proyecto |
| **E** | Fijaciones guiadas vs. convencional | Modo 5 vs. modo 1 | Abierta. Es la condición más parecida a la lectura real |

**En la v1 se ejecutan B y D** (doc. 10 §176d). **A** es la línea base y se hace siempre. **C** no se ejecuta como experimento preregistrado y, con el corpus del MVP, **tampoco tiene datos que analizar**: la idea era que cada sesión de entrenamiento con texto curado dejara una observación pareada con y sin ORP (doc. 07 §7.1), gratis y como análisis exploratorio, pero el par de la sesión completa son dos trozos **seguidos del mismo texto** y cada texto curado es de un solo trozo, así que el par lee siempre un texto **propio** con preguntas generadas y la regla de oro de doc. 06 §1 lo deja fuera (doc. 06 §2.5, y el resumen de la sesión lo dice). **C se retira de la v1** (26-09-2026, al abrir la fase 8): la salida que quedaba —que el par admitiera dos curados de la misma familia de género— cuesta dos conjuntos por sesión y está fuera del presupuesto de doc. 06 §2.5. Queda descrito y sin poderse empezar, como **E**, y el catálogo de la fase 8 lo dice con esas palabras (`ExperimentAvailability.NO_DATA_SOURCE`). **E** queda preconfigurado para cuando el corpus dé de sí. El motivo del recorte es el presupuesto de corpus del doc. 06 §2.5, y el de elegir B y D es que B pone a prueba la afirmación central del método y D es la única condición cuyo resultado el doc. 01 no se atreve a predecir.

**Que las predicciones de B y C sean negativas es intencionado.** Si el experimento las confirma, el usuario habrá aprendido algo verdadero sobre su propia lectura. Y si las refuta, habrá aprendido algo más interesante todavía. En ambos casos gana. Una app que predijera "el ORP te hará leer más rápido" estaría montando un experimento cuyo resultado ya ha decidido.

### 3.1 Diseño de cada ejecución

```kotlin
class ExperimentRunner(private val seed: Long) {
    fun plan(arms: List<String>, sessionsPerArm: Int, texts: List<TextSegment>): List<PlannedSession> {
        // reproducible también entre versiones de Kotlin, que no garantizan la secuencia de
        // Random(seed): el mismo generador que el reparto A/B del ORP (G20, fase 1)
        val rng = SplitMix64Random(seed)

        // 1. Contrapeso ABBA por bloques de 4 → neutraliza tendencias lineales de aprendizaje
        val order = buildList {
            repeat(sessionsPerArm / 2) {
                val (a, b) = if (rng.nextBoolean()) arms[0] to arms[1] else arms[1] to arms[0]
                addAll(listOf(a, b, b, a))
            }
        }

        // 2. Textos equiparados por dificultad, emparejados y repartidos.
        //    Hacen falta 2 × sessionsPerArm segmentos curados nunca leídos: 24 con 12 por condición
        //    (presupuesto en doc. 06 §2.5)
        require(texts.size >= 2 * sessionsPerArm) { "corpus insuficiente para este experimento" }
        val pool = texts.sortedBy { it.difficultyScore }.chunked(2)
        //    de cada par, uno a cada condición: las dos ven la misma dificultad media

        // 3. Variantes de preguntas rotadas: nunca la misma variante dos veces seguidas
        return /* ... */
    }
}
```

### 3.2 El informe

Al terminar, la app presenta los resultados y **no dice cuál es mejor**. *Una nota de la fase 4:* la fila de retrocesos solo compara dos condiciones que tengan ←. Contra el modo 1 —el experimento B— no la hay: lo que el modo 1 guarda son marcas de relectura (doc. 03 §2.4), que van en su propia fila y no al lado de los retrocesos.

```
┌────────────────────────────────────────┐
│  ¿Me sirve el ORP?          12 + 12 s. │
├────────────────────────────────────────┤
│                  ORP ON      ORP OFF   │
│  WPM real         441          438     │
│  Comprensión      84 %         86 %    │
│  Vel. efectiva    371          377     │
│  Retrocesos/100   1,2          1,0     │
│  Fatiga visual    4,1          3,8     │
│                                        │
│  Diferencia en vel. efectiva: −6       │
│  Dispersión entre sesiones:  ±34       │
│                                        │
│  ⚠ La diferencia observada (−6) es     │
│    mucho menor que la variación normal │
│    entre tus sesiones (±34). Estos     │
│    datos no distinguen las dos         │
│    condiciones.                        │
│                                        │
│  Tu predicción: diferencia ≥ +20 a     │
│  favor de ORP ON. → No se cumple.      │
│                                        │
│  Tu conclusión ______________________  │
│                        [ Guardar ]     │
└────────────────────────────────────────┘
```

Dos decisiones deliberadas:

1. **Se compara la diferencia con la dispersión propia**, no con un valor p. Con 12 sesiones por condición, un contraste formal daría una falsa sensación de rigor. "La diferencia es menor que tu variación normal" es informativo, honesto y comprensible.
2. **La conclusión la escribe el usuario.** La app pone los números; interpretarlos es del que investiga.

---

## 4. Transferencia

La parte más importante del encargo (punto 36) y la que casi ninguna app de lectura rápida tiene, porque es la que puede demostrar que no funciona.

### 4.1 Las seis pruebas

| # | Prueba | Cuándo | Qué demostraría |
|---|---|---|---|
| 1 | RSVP, texto nuevo | Cada 10 sesiones | Mejora dentro del formato entrenado |
| 2 | **Texto convencional** | Cada 10 sesiones | **Que la mejora sale del formato** |
| 3 | Texto nuevo, género no entrenado | Cada 20 sesiones | Que no es específica del tema |
| 4 | Texto difícil (dificultad > 0,7) | Cada 20 sesiones | Que aguanta bajo carga |
| 5 | Comprensión a 10 min | Dentro de cada prueba | Que no es memoria inmediata |
| 6 | Retención a 24 h | Al día siguiente | Que queda algo |

**La prueba 2 es el juez del proyecto.** Si después de 40 sesiones la velocidad efectiva en texto convencional no se mueve, el entrenamiento ha mejorado el manejo de la app y nada más. La app debe ser capaz de decirlo y debe decirlo con estas palabras.

### 4.2 Condiciones estrictas

- **Siempre con corpus curado**, variante nunca usada antes por ese usuario (doc. 06 §1).
- **Siempre en modo 1** para la prueba 2, sin marcapasos, sin guía, sin nada. Una página normal.
- **Textos equiparados** con el de la prueba anterior por dificultad (±0,05) y longitud (±10 %).
- **Misma hora del día ±3 h** cuando sea posible: la velocidad de lectura varía con la hora y el cansancio, y con N=1 esa variación es grande comparada con el efecto que se busca.
- La app **no avisa de cuál es la prueba clave**, para no provocar un esfuerzo extra en la prueba 2.

### 4.3 Presentación

```
Velocidad efectiva en texto convencional  (prueba de transferencia)

420 ┤
    │                                        ●
390 ┤                            ●      ●
    │                  ●
360 ┤        ●   ●
    │  ●
330 ┤
    └──┬─────┬─────┬─────┬─────┬─────┬─────┬──
       0    10    20    30    40    50    60  sesiones de entrenamiento

Línea base (sesión 0): 341     Última: 418     +23 %
```

Junto al gráfico, siempre, la misma nota: *«Un solo usuario, sin grupo de control. La mejora puede deberse al entrenamiento, a la práctica de hacer estos tests, o a las dos cosas. La comparación más informativa es con tu propia línea base, y aun así es una observación, no una demostración.»*

### 4.4 Control de práctica de la prueba

Hacer una prueba de comprensión 6 veces te hace mejor haciendo pruebas de comprensión. Una forma barata de estimar ese efecto: repetir la línea base **antes** de empezar el entrenamiento, dos veces separadas por una semana. La diferencia entre esas dos medidas, sin entrenamiento de por medio, es una estimación del efecto de práctica de la propia prueba. Cuesta dos sesiones y vale mucho.

---

## 5. Eye tracking (fase 10, experimental)

### 5.1 La interfaz se define ya, en fase 1

```kotlin
interface GazeSource {
    val id: String
    val isExperimental: Boolean
    val nominalHz: Float
    suspend fun calibrate(points: List<GazePoint>): CalibrationResult
    fun samples(): Flow<GazeSample>
    fun stop()
}
```

Definirla en la fase 1 cuesta media hora y evita reescribir el lector en la fase 10. La implementación `NoOpGazeSource` es la que se usa hasta entonces. Está en `:tracking:api` desde la fase 1; los puntos son `GazePoint(x, y)` en píxeles y no el `Offset` de Compose, para que el módulo siga siendo Kotlin puro.

### 5.2 Lo que se mediría

Posición de mirada, fijaciones (detectadas por dispersión: umbral de ~1° durante ≥ 100 ms), duración de fijación, sacadas, **regresiones**, estabilidad respecto al ancla, y distancia entre la fijación y el OVP estimado.

Esta última es la que cerraría el círculo del ORP: permitiría comprobar si el usuario **de verdad** está fijando donde el algoritmo coloca el ancla. Si no lo hace, el modo ORP no está haciendo lo que cree.

### 5.3 Advertencia, con todas las letras

Una webcam frontal de móvil da una precisión del orden de **1–2 grados en el mejor caso**, con buena iluminación, cabeza quieta y calibración reciente. Eso son varios caracteres a distancia de lectura. Es insuficiente para localizar la fijación **dentro de una palabra**, que es precisamente lo que haría falta para validar el ORP.

Consecuencias, y no son negociables:

- El eye tracking con webcam se etiqueta **EXPERIMENTAL** en toda la interfaz.
- Sus datos van a una base de datos aparte y **no alimentan el algoritmo adaptativo**.
- Las métricas derivadas se muestran con su error estimado y con la calidad de la calibración.
- Sirve para lo grueso: ¿la mirada se queda en la zona del ancla o se va? ¿cuántas veces vuelve atrás en lectura convencional? Eso sí es medible con 1–2° de error.
- Todo el procesamiento en el dispositivo. Ningún fotograma sale del móvil ni se guarda. El permiso de cámara se pide solo al activarlo y se puede revocar.
- Hueco para hardware externo (`ExternalGazeSource`) si algún día hay acceso a un eye tracker de verdad, que es la única vía a precisión suficiente.

---

## 6. Tests

### 6.1 Reparto

| Tipo | Dónde | Qué cubre |
|---|---|---|
| **Unitarios JVM** | `:engine:*`, `:domain` | Toda la lógica. Meta: > 85 % en `:engine:*` |
| **Basados en propiedades** | `:engine:*` con kotest-property | Invariantes (§6.2) |
| **Golden / regresión** | `:data:ingest-*` | Fixtures de PDF y EPUB contra `.expected.txt` |
| **Room** | `:core:database` | Migraciones con bases reales de versiones anteriores |
| **Compose UI** | `:feature:*` | Estados, intents, navegación |
| **Captura de pantalla (Roborazzi)** | cada `:feature:*` (doc. 10 §156b) | Una captura por pantalla en `src/test/screenshots/`; la de `:feature:reader` es la **estabilidad del ancla ORP** (doc. 04 §3.3) |
| **En dispositivo real** | bloque de calibración, a mano | Timing real (§7). En la fase 1 no hay tests instrumentados |
| **Simulación** | `tools/simulator` | Convergencia del adaptativo |

### 6.2 Las invariantes que más valor tienen

```kotlin
class ChunkingProperties : StringSpec({
    "ningún grupo parte una palabra" {
        checkAll(textGen, chunkConfigGen) { text, config ->
            val tokens = tokenize(text)
            Chunker(config, monospaceWidth).chunk(tokens).forEach { r ->
                tokens[r.first].start shouldBeGreaterThanOrEqual 0
                text[tokens[r.first].start] shouldNotBe ' '
            }
        }
    }
    "la unión de todos los grupos reconstruye el texto" { /* ... */ }
    "ningún grupo excede el ancho máximo" { /* ... */ }
})

class OrpProperties : StringSpec({
    "el índice está siempre dentro de la palabra" {
        checkAll(wordGen, strategyGen) { w, s -> s.anchorIndex(w) shouldBeInRange 0..w.lastIndex }
    }
    "palabras más largas nunca dan ancla más a la izquierda" { /* monotonía */ }
})

class TimingProperties : StringSpec({
    "modo natural: el WPM efectivo se mantiene dentro del ±2 % del nominal" {
        checkAll(textGen, Arb.int(100..900)) { text, wpm ->
            val d = schedule(text, wpm, TimingMode.Natural(defaults))       // DoubleArray, ms
            val effective = text.wordCount * 60_000.0 / d.sum()
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }
    "modo constante: dentro del ±0,5 %" { /* igual, con TimingMode.Constant */ }
    "tras cuantizar a 60, 90 y 120 Hz el WPM del bloque sigue dentro del ±2 %" {
        // el test que habría detectado el redondeo por duración de doc. 02 §2.3
        checkAll(textGen, Arb.int(100..900), Arb.element(60, 90, 120)) { text, wpm, hz ->
            val scheduler = PresentationScheduler(itemsFor(text, wpm), frameNanos = 1_000_000_000L / hz)
            val effective = text.wordCount * 60e9 / scheduler.totalNanos
            effective shouldBe (wpm.toDouble() plusOrMinus wpm * 0.02)
        }
    }
    "ningún instante cuantizado se aleja más de medio fotograma del nominal" { /* ... */ }
})

class SyllableProperties : StringSpec({
    "casos canónicos del español" {
        forAll(
            row("país", 2), row("aéreo", 4), row("cuidado", 3), row("día", 2),
            row("ciudad", 2), row("pingüino", 3), row("concentración", 4), row("buitre", 2),
            row("ahí", 2),
            // RAE (G10, fase 1): la h intercalada no separa y dos débiles son diptongo con tilde
            row("prohibir", 2), row("cuídate", 3),
        ) { w, n -> SpanishSyllables.count(w) shouldBe n }
    }
})

class MetricsProperties : StringSpec({
    "la comprensión corregida nunca supera la bruta" { /* ... */ }
    // Solo para chance_corrected_v1 y thresholded_v1: linear_v1 (wpm × c) no descuenta el azar
    // y da un número positivo en el nivel de azar, que es justo su defecto (doc. 04 §7.2)
    "velocidad efectiva = 0 cuando la comprensión está en el nivel de azar" { /* ... */ }
    "la escalera converge a la tasa de acierto objetivo con 3 y con 6 preguntas por bloque" { /* doc. 04 §6.1 */ }
})
```

En `TimingProperties`, `text.wordCount` son las palabras que escribió el generador de textos, no las que cuenta el plan: el plan renormaliza hacia su propio recuento, así que dividir por él solo comprobaría que la bisección converge. Por lo mismo, los instantes cuantizados se comparan con la suma acumulada de las duraciones del plan, no con los instantes nominales del propio planificador. El modo constante tiene también su versión cuantizada, dentro del ±0,5 %. Así está en el código, y el test se probó con mutación (revisión de los motores, fase 1).

Y el test que vigila la honestidad del producto:

```kotlin
class ForbiddenClaimsTest : StringSpec({
    val forbidden = listOf(
        // (?<!…) excluye la negación: «No amplían tu campo visual» es un aviso obligatorio (doc. 07 §4),
        // no una afirmación prohibida. Sin ella, el test rompería el build con el copy honesto
        Regex("(?<!\\bno )(?<!\\bnunca )amplía?\\w* (tu |el )?campo visual", IGNORE_CASE),
        Regex("garantiza\\w* (una )?(mejor|mayor)", IGNORE_CASE),
        Regex("científicamente (demostrado|probado)", IGNORE_CASE),
        Regex("\\b(1|2|3)\\.?\\d{3} (palabras por minuto|wpm)", IGNORE_CASE),
        Regex("como una foto(grafía)? de la página", IGNORE_CASE),
    )
    /** Excepciones explícitas, cada una con su motivo (doc. 10 §158). Ejemplo legítimo: un texto
     *  🟩 EVIDENCIA que cite a Brysbaert (2019) sobre la imposibilidad de pasar de 1.000 WPM. */
    val allowed: Map<String, String> = mapOf(
        // "help_evidence_speed_ceiling" to "cita de evidencia: niega la cifra, no la promete",
    )
    "ninguna cadena de la app hace afirmaciones prohibidas" {
        allStringResources()
            .filterKeys { it !in allowed }
            .forEach { (key, value) ->
                forbidden.forEach { rx -> withClue(key) { rx.containsMatchIn(value) shouldBe false } }
            }
    }
    "el aviso de campo visual no dispara el test" {
        forbidden.none { it.containsMatchIn("No amplían tu campo visual") } shouldBe true
    }
})
```

Estos cinco patrones eran el punto de partida y dejaban pasar cinco de las ocho frases de doc. 00 §4; «El método de Campayo está demostrado científicamente», por ejemplo, por el orden de las palabras. El test real, en `:core:i18n`, tiene una entrada por frase más la garantía de mejora, en español y en inglés, con las negaciones de las dos lenguas, y comprueba que cada frase literal y su traducción lo disparan y que los avisos que las niegan no (fase 0).

---

## 7. Verificación del timing en dispositivo real

No se puede automatizar en CI, y hay que hacerlo en **cada dispositivo** que se use para experimentos. El procedimiento paso a paso, con las órdenes de `adb`, el formato del registro y la hoja de resultados, está en `docs/timing-verification.md`. Las cuentas las hace `scripts/timing/timing_check.py`: `logcat` para el registro interno, `video` y `compare` para la grabación. En resumen:

1. Modo desarrollador → **Perfilar renderizado GPU** activado.
2. Bloque de calibración (Ajustes → Diagnóstico → Verificación de timing, o `lectio://calibration`): 200 palabras a 400 WPM en modo constante, sin ORP y con el tema oscuro, con una marca de alto contraste en la esquina que alterna blanco y negro en cada cambio de ítem. No deja sesión. Por `adb` se lanza con `--activity-clear-task`: sin él, Navigation reabre la actividad y el tirón salta una palabra (G24, fase 1).
3. Grabar la pantalla con otro móvil a 240 fps (cámara lenta) y contar los fotogramas entre cambios.
4. Comparar con el registro interno de `TimingRecorder`, que el bloque deja en logcat con la etiqueta `LectioTiming`: por ítem, el instante nominal, el real y su diferencia (`nominalOnsetNanos`, `actualOnsetNanos`, `onsetErrorNanos`), desde el inicio del segmento; en la cabecera, `interactions` y `pauses`, que tienen que ser 0, y desde la fase 6 tres campos más —`measuredFrameNanos`, `intervals` y `framePeriodValid`— con el periodo de fotograma **medido** durante el bloque y su veredicto contra el declarado: sin cámara no se mide la latencia hasta la pantalla, pero sí si el refresco declarado es el real, y si no lo es, `frameNanos` miente y con él todos los milisegundos del informe (doc. 02 §2.3). `timing_check.py` no los lee: los imprime el informe y los lee una persona. Con una pausa, aunque sea la del panel o un diálogo, la grabación cuenta un tiempo que el registro no cuenta y ya no se pueden comparar (G24, G25).
5. Criterio: error medio < 1 fotograma, jitter p95 < 1,5 fotogramas, ambos **sobre instantes absolutos** desde el inicio del segmento (doc. 02 §2.3; con la velocidad sin tocar, el bloque tiene un solo segmento, G1), no sobre duraciones sueltas, que esconden la deriva acumulada.
6. Repetir con la pantalla a 60, 90 y 120 Hz si el dispositivo lo permite, y con el ahorro de batería activado — **el ahorro de batería limita la tasa de refresco y arruina la medición**; si está activo, la app avisa antes de empezar a leer y la sesión lo guarda en `powerSaveActive` (G5).

Sin este procedimiento, cualquier afirmación sobre "leí a 600 WPM" es un acto de fe.

**En la fase 1, sin cámara.** Por decisión del usuario (19-09-2026), la verificación de la fase 1 fue solo la **interna**: el registro de `TimingRecorder` del bloque de calibración en su móvil, sin la grabación del paso 3 ni la comparación del paso 4. El registro dice en qué fotograma del reloj de Compose apareció cada ítem, no cuándo lo enseñó la pantalla. Sin la cámara no se mide la latencia entre el reloj de fotogramas y la pantalla: una latencia constante no importa, pero una variable (composición, modo de pantalla, un fotograma que el sistema tira) no la ve el registro, y si existe, el registro interno pasa aunque la presentación no. `timing_check.py video` y `compare` quedan para quien haga la verificación externa más adelante, que sigue siendo la única que cierra esa duda en cada dispositivo.

---

## 8. Plan por fases

Cada fase termina con algo utilizable. Las estimaciones suponen trabajo a tiempo parcial y son orientativas.

### Fase 0 — Esqueleto (1 semana)
Proyecto Gradle multimódulo, convention plugins, catálogo de versiones, CI, tema base, navegación vacía, `:core:model`.
**Entregable:** compila, pasa el CI, arranca.
**Estado:** cerrada el 18-09-2026 y fusionada en `main`.

### Fase 1 — MVP de lectura ★ (2–3 semanas)
Pegar texto · tokenizador español con sílabas · `PresentationScheduler` con `withFrameNanos` · RSVP constante y natural · ORP con las 5 estrategias y anclaje medido · controles completos (gestos + teclado) · progreso · guardado local de la sesión · panel de control.
**Entregable:** se puede entrenar de verdad. Cubre 9 de los 15 puntos del MVP del encargo.
**Criterio de aceptación:** `TimingProperties` en verde y verificación en dispositivo real superada.
**Estado:** cerrada el 19-09-2026, en la rama `fase-1-lector`. El criterio se dio por cumplido así: `TimingProperties` en verde en el CI y probada con mutación (§6.2); verificación **interna** en el móvil real del usuario, con el registro de `TimingRecorder` del bloque de calibración y sin grabación a cámara lenta (§7). La hoja de resultados de `docs/timing-verification.md` tiene la fila de ese móvil sin cifras, porque no se registraron, y la pasada del emulador, que no vale para experimentos: la próxima verificación en un dispositivo real debería dejar sus cifras. Además de la lista de arriba, la fase dejó la pantalla de inicio con retomar la sesión (doc. 10 §103d), los ajustes, el bloque de calibración, las fuentes Atkinson Hyperlegible Next y Mono empaquetadas (doc. 10 §109a y §110b), la lista de frecuencias del español para las palabras raras (P7: FrequencyWords 2018, doc. 04 §5.2), las muestras de timing en su propia base, `timing.db`, fuera del respaldo en la nube (doc. 03 §5.1), y la interfaz `GazeSource` que pide §5.1. Sus sesiones se guardan con `plannedBy = FREE` y sin nivel, y no cuentan para niveles ni series (doc. 10 §168). Queda sin hacer la poda de las muestras de timing a los 6 meses (doc. 10 §29b): `TimingDao.pruneRecordedBefore` existe, pero nada la llama todavía. Tampoco se abre el panel al pausar (doc. 10 §107d): solo con la pulsación larga (doc. 07 §2.7). Las decisiones que la fase tomó sobre la marcha (G1–G25) están en doc. 09 §8.

### Fase 2 — Ingesta (2 semanas)
PDF con PdfBox + cadena de limpiadores · TXT/Markdown · pantalla de revisión · biblioteca · selección de páginas y capítulos · métrica de calidad de extracción.
**Entregable:** entrenar con los propios libros. **MVP del encargo completo salvo comprensión.**
**Criterio de aceptación:** los fixtures de doc. 05 §7 (sin EPUB) contra su `.expected.txt`, un PDF del usuario importado, revisado y leído por trozos en su móvil, y el CI entero en verde.
**Estado:** en cierre el 20-09-2026, en la rama `fase-2-ingesta`, que sale de `main` con la fase 1 fusionada. De los tres criterios, los fixtures y el CI están comprobados; la lectura del PDF propio en el móvil del usuario es la que queda, y es la que puede mandar a recalibrar la métrica de calidad y el troceo, porque todo lo demás se ha medido con prosa generada.

Qué dejó la fase 2:

- **Cuatro módulos nuevos**: `:engine:ingest` (el modelo intermedio, los nueve limpiadores, la composición, el troceo y la calidad, Kotlin puro), `:data:ingest-pdf` (PdfBox tras el puerto de `:domain`), `:data:ingest-text` (TXT, Markdown y texto compartido) y `:feature:library`. Con ellos, 30 módulos (doc. 02 §3).
- **La cadena de ingesta entera** de doc. 05: extracción con coordenadas, los nueve limpiadores con su orden corregido (§1.3), la composición reversible, el troceo por programación dinámica (§5.2) y la métrica de calidad (§7), toda ella detrás de puertos y sin Android en el motor.
- **Las pantallas**: importar un fichero con su revisión, la biblioteca, la ficha de cada texto, el inicio rehecho (doc. 07 §8), el lector leyendo trozos (doc. 05 §5.3) y la sección Entrenamiento de Ajustes (doc. 07 §9). Compartir con Lectio desde otra app (doc. 02 §4).
- **La base de datos v2 y v3** (doc. 03 §4): `text_segment` con capítulos y trozos, el borrado lógico, la procedencia de la importación y `charCount` por segmento, cada salto con su migración y su test.
- **H6 cerrado**: `SpanishSyllables.isPlausible` valida ataques, núcleos y codas sílaba a sílaba (doc. 04 §1.1), y la lista de frecuencias pasa a las 50.000 formas para poder preguntar si una palabra existe sin cambiar qué palabras son raras (doc. 04 §5.2).
- **Sin OCR y sin EPUB**, a propósito: el PDF escaneado se detecta y se dice (doc. 05 §2.1); el EPUB es de la fase 9.

Qué queda abierto al cerrarla, por orden de urgencia:

1. **El editor de la revisión con un libro entero** (doc. 05 §4): el campo maqueta todo el texto y con 300 páginas la pantalla se queda colgada al abrirlo. Hay que decidir si el editor trabaja por capítulo o por trozo, o si se pone un tope, y medirlo con el PDF real del criterio de aceptación.
2. **Con qué fórmula se midió la dificultad congelada de cada sesión** (doc. 03 §2.3): decisión, no arreglo, y hay que tomarla antes de tocar la fórmula.
3. **Recalibrar la calidad de la extracción y sus umbrales** con los fixtures y con PDF reales antes de usar `extractionQualityLow` para excluir sesiones (doc. 05 §7).
4. **La heurística de género** no se ha comparado con ningún género corregido a mano todavía; `genreSuggested` guarda desde ahora lo que hace falta para hacerlo (doc. 03 §2.1).
5. **El salto entre dos páginas que no son seguidas** (doc. 05 §3.4 y §5.1): el flujo del cuerpo encadena las líneas sin mirar el número de página, así que con un rango con huecos («12-18, 25») la última palabra cortada de la 18 se une con la primera de la 25, y el salto de párrafo se decide como si fueran seguidas. La especificación prometía lo contrario desde antes de escribir el código; lo que falta es que el flujo lo sepa, en un solo sitio para §3.4 y §3.5.
6. **El compuesto cortado por una sílaba solo se recorta por la izquierda** (doc. 05 §3.4): `franco-ale-` / `mán` sale bien y `teó-` / `rico-práctico` deja «teó-rico-práctico», porque la unión se juzga con la segunda parte entera y ninguna regla reconoce una cadena con guion. Es raro y no rompe nada más que esa palabra.
7. De la fase 1 siguen pendientes la poda de las muestras de timing (doc. 10 §29b), la ventana de 30 minutos para retomar, que cuenta desde el comienzo de la sesión y no desde la última lectura (§103d), y abrir el panel al pausar (§107d). *La poda la cerró la fase 2 y §107d la fase 4.*
8. La búsqueda en el texto completo, que espera a tener más de treinta textos (doc. 05 §6), y `MIN_STEM = 3` en los sufijos de abstracción, que deja fuera «acción» y «nación» (doc. 04 §5.2).

Las decisiones que la fase tomó sobre la marcha están en doc. 09 §9.

### Fase 3 — Comprensión ★ (2–3 semanas)
Corpus curado inicial (12 textos × 2 variantes × 6 preguntas = 144 ítems) · generador heurístico local con sus 6 tipos · puerta de calidad · pantalla de test · puntuación con corrección por azar · velocidad efectiva · resumen de sesión · estadísticas básicas.
**Entregable:** **MVP del encargo completo.** A partir de aquí ya se mide, no solo se lee.
**Nota:** el corpus es el trabajo dominante de esta fase. Conviene empezarlo durante la fase 2.
**Criterio de aceptación:** los 168 ítems revisados por el usuario contra los tres filtros de doc. 06 §2.3, una sesión medida de principio a fin en el móvil, el resumen con los tres números de doc. 10 §123 y el CI entero en verde.
**Estado (20-09-2026):** la máquina está entera y el corpus, escrito pero **sin firmar**. Hecho: el esquema del corpus y su validador de veintiuna reglas (A1–A2), los doce textos con cero errores (A3–A4), `lectio.db` v4 con las tres tablas de la comprensión y v5 con la reserva de texto, `:engine:metrics` con las dos escalas y las tres fórmulas, `:qgen:api` con la puerta de calidad, `:qgen:local` con los seis tipos de §3.1, `:qgen:curated` con la regla de la calidad A, el `QuestionResolver` con la regla de oro, `:data:corpus` cargando el corpus del APK, `:feature:comprehension` con el cuestionario y la corrección, el modo 1, `:feature:stats` y las tres palancas de Ajustes.
Fusionada en `main` con el PR #6 el 20-09-2026. Falta **A5**, la revisión humana de los 168 ítems, que es lo único que los sube a calidad A. Mientras tanto viajan como **B**: se puede entrenar con ellos y **no** se puede hacer una línea base, porque la regla de oro no la admite. Lo que eso arrastra está en doc. 09 §10.

### Fase 4 — Grupos y fijaciones (2 semanas)
Agrupación por programación dinámica · modo grupos · modo fijaciones guiadas · 2 y 3 fijaciones por línea · niveles de guía · lectura convencional cronometrada.
**Estado (21-09-2026):** hecha en la rama `fase-4-grupos` y en revisión con el PR #10. Salió de la rama de la fase 3 antes de que se fusionara, y lleva ya `main` con ella (PR #6) y las subidas de Dependabot. No estaba en el camino corto de la v1 (doc. 10 §166d) y se hizo porque la pidió el usuario. Hecho: `:engine:chunking` con el `Chunker` por programación dinámica en píxeles y el `LineZoner`; el modo 4, con los grupos en la misma línea temporal que el RSVP, así que el modo 4 y el 2 duran lo mismo al mismo WPM cuando el tiempo da para los grupos; el modo 5, con las zonas como grupos sobre la página del modo 1; de 1 a 3 fijaciones por renglón y los cuatro niveles de guía; y el modo 1 entero —páginas, marcas de relectura y el marcapasos como modo aparte—, que mide el tiempo de quien lee sin el segundo plano. Además, las estadísticas por modo y dos pendientes de la fase 1 (doc. 10 §39d y §107d). Tres revisiones adversariales, y el CI entero en verde con 137 suites y 1.201 tests.
Falta **probarlo en el móvil**: nada de la fase se ha visto fuera de los tests y de las capturas de Robolectric. Lo que queda abierto, y las 34 decisiones tomadas sobre la marcha (G62–G95), están en doc. 09 §11. La auditoría de datos del cierre añadió las tres últimas: la letra del lector ya no sigue la escala del sistema (G94), el bloque del modo 1 guarda su segmento y sus muestras, y el reparto del tiempo de los grupos se recalcula en vez de guardarse (G93).

### Fase 5 — Adaptativo y niveles (2–3 semanas)
Escalera micro · ajuste psicométrico meso · detección de meseta y sondeos · modulación por fatiga · 9 niveles con desbloqueo · pantalla de fatiga · perfil de usuario · `tools/simulator` con sus criterios de aceptación.
**Entregable:** entrenador completo. **Fin de la v1 propuesta.**
**Estado:** cerrada el 23-09-2026 en la rama `fase-5-adaptativo`, que sale de `main` con la fase 4 fusionada (PR #10), y en revisión con su PR. Hecho, en tres oleadas de agentes con revisión adversarial y el CI entero en verde tras cada integración: `:engine:adaptive` —la escalera, la curva psicométrica con su prior y su ±, las reglas, la fatiga, la meseta y el sondeo, los nueve niveles como datos y el controlador que explica cada ajuste—; `lectio.db` v6, con `session.role` y cinco tablas (`fatigue_report`, `adaptive_state`, `adaptive_update`, `level_progress` y `user_profile`); en `:domain`, el cierre idempotente y transaccional de cada sesión, el barrido de pendientes, `SuggestedStart` y `PlanProgramSession`; las pantallas de fatiga y de resumen con «Qué cambia», `:feature:profile` con «Entrenar», y `:tools:simulator` con los criterios de doc. 04 §6.5 como tests del CI.
**El criterio no se cumple entero, y es una decisión:** los criterios del adaptativo se cumplen en tres pares de nueve, y el usuario decidió el 23-09-2026 que el algoritmo entre igualmente, con lo que no se cumple escrito en doc. 04 §6.5 y su causa (doc. 10 §159). La sesión del programa **era** un solo bloque en el modo 5 (histórico): la de varios bloques de doc. 07 §7.1 pasó a la fase 6, el mismo día, y allí esa sesión de un bloque desapareció. Falta probarla en el móvil. Las decisiones que tomó el código (G96–G140), en doc. 09 §12.

### Fase 6 — Ejercicios (2 semanas)
Campo visual con escalera · lectura en columnas · los 6 ejercicios de procesamiento · calentamiento visual · sesiones completas de 27 min y cortas de 8 min.
**Arrastraba:** de la fase 5, la sesión de varios bloques —pasos con su texto y su configuración, el par con y sin ORP del resumen y la palanca de grupos de los niveles 2 y 4 (doc. 09 G133)—; de la fase 3, los dos ejercicios de la línea base (doc. 10 §84d). Hecho todo, con una salvedad: **G133 se cierra solo por fuera**, porque el paso de grupos no lleva preguntas y el criterio de los niveles 2 y 4 sigue midiéndose en el modo 5 (doc. 07 §6, doc. 09 §13).
**Criterio de aceptación** (fijado al abrirla, el 23-09-2026): cada ejercicio converge a su umbral con un observador simulado y es reproducible por semilla; ningún estímulo que se desvía un fotograma pasa sin quedar marcado; una sesión completa y una corta de principio a fin en el emulador, y retomadas tras matar el proceso a mitad; el par con y sin ORP en el resumen; la migración v6 → v7 con su test y el CI entero en verde. Y del usuario, una sesión completa en su móvil.
Las decisiones de la apertura, en la cabecera de doc. 10.

**Estado:** **cerrada el 24-09-2026** en la rama `fase-6-ejercicios`, que salió de `fase-5-adaptativo` antes de su fusión y a la que se trajo `main` con la fase 5 ya dentro (PR #11). Hecho, en cinco oleadas de agentes con revisión adversarial de tres lentes por tarea y el CI entero en verde tras cada integración: **`:engine:drills`** (el ensayo en fotogramas con su comprobación exacta, la escalera al 80 % con su umbral censurado, los ocho generadores con semilla, la geometría del campo visual, los niveles y el calentamiento); **`lectio.db` v7** con `session_step`, el espejo del paso 0 de las sesiones de un texto, `drill_result` y `drill_trial`; en **`:domain`**, `PlanTrainingSession`, `PlanBaselineSession`, `StartTrainingSession`, `NextStep`, `FinishTrainingSession`, la lectura y las preguntas de un paso, y el adaptativo y los niveles **por pasos**; y las pantallas: `:feature:drills` (módulo **40**, los ocho ejercicios y el calentamiento), el lector y el modo 1 leyendo un paso, el texto continuo en dos columnas, el cuestionario sobre un paso, el **anfitrión** `TrainingSession` con la navegación entera, el resumen y la fatiga por pasos, las estadísticas por pasos con su apartado de ejercicios, «Entrenar», Ajustes, el inicio, la ficha del texto y la tarjeta de la **línea base** en el perfil. Un módulo nuevo: **40** en total. Las decisiones que tomó el código (G153–G220), en doc. 09 §13; las conjeturas 🟦, en doc. 01 §2.13.

**El criterio de aceptación, punto por punto** (comprobado el 24-09-2026):

| Criterio | Veredicto |
|---|---|
| Cada ejercicio converge a su umbral con un observador simulado y es reproducible por semilla | **Cumplido.** `ConvergenceTest`: las ocho escaleras dejan la tasa real a menos de 0,02 del 0,80 en 2.000 ensayos, y en 100 pasadas el 90 % da un umbral a menos de un ancho de la zona de transición del verdadero. Reproducible: cada ensayo sortea con una semilla derivada de la de la pasada y su índice, con `SplitMix64Random` y `SeededDraws` sobre `nextBits` (no sobre los helpers de la biblioteca estándar, que pueden cambiar entre versiones de Kotlin), y hay un vector fijo en los tests. **Es convergencia en simulación, no una medida**: los números son conjeturas (doc. 01 §2.13). |
| Ningún estímulo que se desvía un fotograma pasa sin quedar marcado | **Cumplido.** `TrialRun.evaluate()` compara cada estímulo por su ítem, en fotogramas **y** en tiempo con 1,25 ms de tolerancia, y en una serie compara cada estímulo y no la suma; un ensayo marcado no mueve la escalera y se repite con otro estímulo. Tests de propiedad con pérdidas de fotogramas al azar contra una verdad calculada aparte. Lo que esto **no** cubre, y el código no finge lo contrario: que el compositor pierda su plazo después de que la app entregó el fotograma (doc. 02 §2.3). |
| Una sesión completa y una corta de principio a fin en el emulador, y retomadas tras matar el proceso a mitad | **Cumplido, y solo después de arreglar un defecto bloqueante.** Emulador Pixel 7, API 36, APK de depuración, la app en español. Se recorrieron enteras la completa (once pasos), la corta (cuatro) y la línea base (seis), más un ejercicio suelto y la lectura en columnas; se retomó tras `force-stop` en una lectura, en unas preguntas y en un ejercicio, y las tres se comportaron como prometen (la lectura reempieza su trozo, las preguntas son las mismas, el ejercicio empieza de nuevo); cero excepciones de la app en el logcat. **Tal como estaba la rama, el criterio fallaba al primer toque**: el puente de navegación de la oleada 3 seguía ahí y «Empezar» no llevaba a ninguna parte (doc. 09 §13). Se borró, y con él la prueba pasa. |
| El par con y sin ORP en el resumen | **Cumplido.** El resumen de una completa enseña «RSVP sin ORP 2 de 3 · con ORP 3 de 3 · los dos a 350 WPM», en recuentos y no en porcentajes (doc. 07 §7.4), con el aviso de que tres preguntas no permiten comparar. **Con una salvedad que cambia lo que el par sirve**: hoy el par lee siempre un texto propio con preguntas generadas, así que **no cuenta para el experimento C**, y el resumen lo dice (doc. 06 §2.5). |
| La migración v6 → v7 con su test | **Cumplido.** `MIGRATION_6_7` con fixtures de fragmento, tramo, evento y respuesta, y el paso 0 de cada sesión comprobado campo a campo contra la suya, incluida una sesión cerrada e incompleta. **No se ha ejecutado en un dispositivo ni con datos reales**: el test corre con el SQLite de Robolectric, más nuevo que el 3.18 de la API 26; la migración no usa nada posterior al 3.18 (sin `UPDATE … FROM`), pero eso es una lectura del código y no una prueba. |
| El CI entero en verde | **Cumplido.** `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`: **269 suites y 2.373 tests**, 0 fallos (la fase empezó con 177 y 1.569). El manifiesto fusionado sigue sin declarar `INTERNET` (regla 7, comprobado a mano). |
| **Y del usuario, una sesión completa en su móvil** | **No cumplido.** La fase se ha recorrido en el **emulador**, no en un dispositivo real, y este criterio es del usuario. Lo que el emulador no puede decir: si el timing de una exposición breve se sostiene en su pantalla, si 20 sp es el tamaño adecuado para los estímulos, si la distancia a mano da grados creíbles y si la letra y los márgenes se leen bien. La verificación de timing de §7 **no tiene ninguna fila nueva**: ningún dispositivo de la fase 6 se ha medido. |

**Lo que queda abierto** está en doc. 09 §13: A5 —sin ella la línea base no puede medir nada—, el experimento C sin fuente de datos, G133 cerrado solo por fuera, los números 🟦 sin calibrar y que nada recorre la app componiendo pantallas.

### Fase 7 — Retención y dashboard (2 semanas)
Pruebas diferidas con WorkManager · variantes paralelas · dashboard completo, dibujado con un `Canvas` de Compose y **sin Vico** (26-09-2026: de las cinco capas que pide doc. 07 §8.1, Vico 3 trae hecha una; la biblioteca se queda en el catálogo sin usar) · gráfico WPM×comprensión con curva ajustada · exportación CSV/JSON/paquete de investigación.
**Entregable:** el proyecto deja de medir solo el momento de leer y empieza a medir lo que queda después; y los datos salen de la app en un formato que se puede analizar fuera.
**Criterio de aceptación** (esta fase no lo traía, a diferencia de las fases 1, 2 y 3; se le pone al abrirla): una sonda de 24 h **programada, disparada y respondida** en el móvil del usuario; el paquete de investigación abierto en R o Python con su diccionario de variables, y un `lectio-full.json` restaurado sin perder nada; el gráfico de doc. 07 §8.1 dibujado sobre sesiones reales, con la curva de la fase 5; y el CI entero en verde.
**Estado:** abierta el 24-09-2026 en la rama `fase-7-retencion`, que sale de `fase-5-adaptativo` —la fase 5 está cerrada y en revisión con el PR #11— y no de `main`, como la fase 4 salió de la 3.

**El criterio de aceptación, punto por punto** (26-09-2026, con los grupos 1, 2 y 3 cerrados):

| Punto | Veredicto |
|---|---|
| Una sonda de 24 h **programada, disparada y respondida** en tu móvil | **Cumplido por dentro; falta lo tuyo.** La cadena entera existe y se recorre en los tests: al cerrar una lectura se anotan sus dos citas (G324), `WorkManagerRetentionScheduler` las encola con un trabajo único por sonda, `RetentionProbeWorker` despierta y avisa —el primer aviso del proyecto, con su canal y su permiso—, el toque abre la pantalla de responder por enlace profundo, y responderla cierra la sonda con su comprensión bruta. Apagar el interruptor cancela lo encolado y el arranque respeta el estado. **Lo que ningún test sustituye**: que en tu móvil el aviso llegue a la hora que pusiste y que la sonda esté ahí al día siguiente |
| El paquete de investigación **abierto en R o Python** con su diccionario | **Cumplido por dentro; falta lo tuyo.** Ya tiene botón: Ajustes → Datos exporta el paquete, el volcado y las sesiones en CSV, y cada uno dice para qué es y en qué se diferencia del de al lado. **Nadie lo ha abierto todavía en R ni en Python**, que es el punto |
| Un `lectio-full.json` **restaurado** sin perder nada | **Cumplido por dentro; falta lo tuyo.** Botón de restaurar, con las tres negativas de `BackupRefusal` dichas cada una a su manera y el informe de qué entró, qué ya estaba y qué se dejó fuera con su motivo. Y desde esta fase el volcado lleva la **marca de discontinuidad** (G320): restaurar en un tercer móvil ya no pierde el salto anterior. **Ningún fichero real se ha restaurado** |
| El gráfico de doc. 07 §8.1 sobre sesiones reales, con la curva de la fase 5 | **Cumplido por dentro; falta lo tuyo.** El gráfico existe, con selector de bucket, curva reajustada, banda del 95 %, la línea de objetivo **en la escala corregida** con los dos números (G329) y la sostenible con su ±; y dice dónde deja de ser sus datos (G330). **Sobre sesiones reales, no**: las capturas se dibujan con fixtures |
| El CI entero en verde | **Cumplido.** `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`: **311 suites y 2.866 tests**, 0 fallos (la fase empezó con 269 y 2.373). La regla 7 comprobada a mano sobre el manifiesto fusionado: no hay `INTERNET` (G323) |

De los cinco puntos, **uno cumplido y cuatro cumplidos por dentro**: lo que falta de los cuatro es lo
mismo, **que los uses tú**, y es lo que ningún test puede sustituir. La fase deja de estar bloqueada por
el entorno —la máquina de siempre compila, regraba capturas y llega a `dl.google.com`— y pasa a estarlo
por lo único que no se puede delegar.

**El barrido de honestidad** (`docs/00` §4) no encuentra ningún incumplimiento en las **1.284 claves por
idioma** de los once módulos, y `ForbiddenClaimsTest` pasa con su lista de excepciones vacía. Sí encontró
seis afirmaciones que fallan por P1, todas arregladas (G332, G333): la peor decía que una sonda tiene
tres o cuatro preguntas cuando pide seis, y justificaba no dar un porcentaje con que «diría más de lo que
miden» —que con seis ítems es falso—. Es el error simétrico de G315 en su forma más difícil de ver: no
exagera, se queda corta, y suena prudente.

**Qué queda para cerrarla** (25-09-2026), cruzando lo que esta sección, `docs/03` §5, `docs/06` §7 y
`docs/07` §8–§9 especifican contra lo que hay escrito. El orden lo manda una sola cosa: cualquier
cambio de pantalla deja `verifyRoborazziDebug` en rojo hasta que alguien regrabe las capturas, así que
todo lo que no es interfaz se escribe antes y las pantallas se hacen de una sentada.

**1. El desbloqueo — hecho el 25-09-2026**, en la máquina de siempre (Windows, con SDK y con
red). Era el cuello de botella de casi todo lo demás:

- ✅ **El `8.json` de `LectioDatabase`, comprometido.** No faltaba por `.gitignore`: faltaba
  porque el contenedor de la fase nunca compiló. Generado con `:core:database:kspDebugKotlin`
  (v8, 18 tablas, `identityHash` `a1755d46…`). La misma pasada reescribió `6.json` y `7.json`
  **byte a byte idénticos** —solo cambió su fecha—, que es la comprobación de que el
  esquema se genera igual aquí que en el CI. **La v9 ya se puede abrir** (G296).
- ✅ **Al catálogo, cinco versiones y no cuatro.** `androidx.work:work-runtime-ktx` y
  `work-testing` 2.12.0, `androidx.hilt:hilt-work` **y `hilt-compiler`** 1.4.0, y
  `com.patrykandpatrick.vico:compose-m3` 3.3.1. La quinta se descubrió al leer la
  documentación: `@HiltWorker` necesita **dos** procesadores, el de Dagger y el de AndroidX
  encima suyo, y sin el segundo el fallo no sale al compilar sino al inyectar (G295).
  Comprobado que las cinco **resuelven** con los repositorios y el Gradle del proyecto, no solo
  que existan; de Vico, además, que publica variante de Android (`compose-m3-android`). Y Vico
  estrena grupo en Dependabot, porque su grupo Maven no empieza por `androidx` y no caía en
  ninguno.
- ✅ **El trabajador de WorkManager vive en `:data:sessions`**, sin módulo nuevo: sigue en 41.
  Ya tiene `Context`, Hilt y el proveedor de `RoomRetentionRepository`, y el trabajador no
  decide nada —eso es `ScheduleRetention`, en `:domain`— sino que despierta y llama, así
  que un `:data:retention` propio lo habría separado del repositorio al que llama en cada
  disparo. Escrito en `docs/02` §3 (G294).

**2. Kotlin puro, que no necesita compilar — HECHO** (25-09 y 26-09-2026), en cuatro oleadas de
agentes con revisión adversarial y el CI entero en verde al integrar: **294 suites y 2.688 tests**, 0
fallos (el grupo empezó con 269 y 2.373). Las decisiones, **G297–G319** en `docs/09` §14.

- ✅ **El caso de uso que abre y cierra una sonda** (`OpenRetentionProbe` / `AnswerRetentionProbe`).
  La sonda **resuelve su propio conjunto**: `retention_probe.questionSetId` es el que gastó la
  inmediata, y servirlo preguntaría a las 24 h lo que el lector ya respondió (§97b). Cuatro cuidados de
  medida, con su test cada uno (G311).
- ✅ **El umbral de la ventana de gracia y la mitad «d» de §96**: `RetentionWindows` en
  `:engine:metrics`, el 25 % 🟦, y `elapsedProbes` con el filtro de tiempo dentro de la consulta
  (G297, G298, G302).
- ✅ **Los ajustes de las sondas en `UserSettings`**, cuatro y no dos, con el arreglo del P1 de Ajustes
  (G304, G305).
- ✅ **`ExportStateStore` y la copia diaria**, a `Documents/Lectio/lectio-full-AAAA-MM-DD.json` vía
  MediaStore; en la API 26–28 **no escribe y lo dice** (G307, G312). El disparo periódico es del grupo 3.
- ✅ **Los agregados del dashboard**, gráfico y tarjetas, con la curva **reajustada** desde
  `observedUpdatesOf` y el recuento de lo que cada uno deja fuera (G308, G314, G318).
- ✅ **Las contradicciones documentales**, que eran **seis** y no las dos contadas (G309).

**Lo que costó, y es dato para el grupo 3.** Las lentes adversariales encontraron **treinta** defectos
de medida —afirmaciones falsas, denominadores que faltan, ceros donde hay un «no se sabe»— que ningún
compilador habría visto; y en dos vueltas las tres lentes dijeron «probablemente compila» y no
compilaba. **Ninguna de las dos comprobaciones cubre a la otra** (G319). El defecto más caro fue el
**simétrico**: al arreglar «no digas que puedes medir lo que no mides» se introdujo «dice que no puede
medir una ventana que sí puede», que suena prudente y es igual de falso (G315).

**Lo que queda abierto de la tarjeta de retención**, y va al grupo 3 a propósito: hoy esa tarjeta **no
tiene ni un dato** —nada crea sondas hasta que exista el trabajador— ni pantalla que la consuma, así
que su semántica fina no se puede contrastar contra nada. Tres iteraciones seguidas sobre ella
introdujeron cada una algo nuevo, que es lo que pasa al afinar a ciegas. Lo que los refutadores dejaron
señalado, para comprobarlo **con sondas de verdad delante**:

- Una sonda respondida **antes** de su cita pierde su punto: `elapsedProbes` solo devuelve citas
  vencidas, y el cruce de los puntos con el censo la descarta sin contarla en ninguna casilla.
- Sin hora de aviso —el valor de fábrica— **ninguna sonda llega a `Skipped`**: una respondida es
  `Answered` y una sin responder es `NeverNotified`, así que el censo de omisiones del lector está
  vacío por construcción mientras nadie avise.
- En una base que venga de la **v6**, `MIGRATION_6_7` no rellena `answer.answeredAt`, así que toda
  respuesta anterior cae en «retraso desconocido» y la ventana inmediata puede decir «aún no hay nada
  medido» teniendo datos.
- `CensusReach.Capped` se calcula una vez sobre todas las citas y vale igual para las dos ventanas
  diferidas; y `NeverAsked` no tiene campo de alcance, así que no puede decir desde cuándo cuenta.
- Las dos filas de una ventana diferida sin sondas llevan el mismo `elapsedWithoutNotice`, y quien las
  sume contará el doble. Se dejó así a propósito: colapsarlas rompía el invariante —una ventana con
  cita lleva sus dos filas— que `docs/07` §8.2 respalda con sus cuatro ventanas y que hay probado sobre
  el enum entero.

**3. Detrás del desbloqueo — HECHO** (26-09-2026), en tres oleadas de agentes con revisión adversarial
de tres lentes y el CI entero en verde al integrar. Las decisiones, **G320–G333** en `docs/09` §14:

- ✅ **WorkManager y los avisos.** `WorkManagerRetentionScheduler` (un trabajo único por sonda),
  `RetentionProbeWorker`, `DailyExportWorker` periódico, y `LectioApplication` como
  `Configuration.Provider` con `HiltWorkerFactory`. El primer aviso del proyecto: canal, permiso e
  icono, que no había ninguno. **`markNotified` solo se escribe si el aviso salió** (G321): esa señal
  distingue «avisó y no contestó» de «nunca avisó», y falsearla corrompería la tasa de respuesta.
  Quitar el inicializador por defecto de WorkManager del manifiesto es parte del cableado y no una
  opción: sin él la fábrica de Hilt no se usa nunca y el trabajador falla **al construirse**, y eso
  compila perfectamente (G322).
  Con ello se cablean por fin `ScheduleRetention` al cierre —por los **dos** caminos (G324)— y
  `RescheduleRetention` al arrancar. **La regla 7, rehecha a mano sobre el manifiesto fusionado**: no
  hay `INTERNET`. Lo que sí hay que saber: la app pasa de cero permisos a seis, y **cuatro llegan por
  fusión desde WorkManager** sin que nadie los escriba (G323).
- ✅ **Las pantallas.** La sección 7 «Datos» de Ajustes, con exportar, restaurar, las tres negativas de
  `BackupRefusal` y el informe de la restauración; la pantalla de responder una sonda, con enlace
  profundo desde el aviso y entrada desde dentro de la app; el gráfico de §8.1 y las nueve tarjetas de
  §8.2, en `:feature:stats`, que es donde `docs/02` §3 los pone; y **la entrada a `:feature:stats`**,
  que llevaba inalcanzable desde la fase 3 (G293) y que además solo se abría terminando una sesión
  (G326). 28 capturas nuevas o regrabadas.
- ✅ **La v9**: `device_discontinuity`, su migración, su test y el `9.json` en git. Sin la covarianza,
  que nada necesita (G320).

**Lo que costó, y es dato para la fase 8.** El defecto más caro de cada oleada no fue de código sino de
**reparto**: el cable que justificaba el grupo entero —anotar las citas al cerrar una lectura— se quedó
sin dueño porque el cierre vive en `feature/`, que estaba asignado a otros para sus pantallas. Lo
encontraron las tres lentes a la vez, y al arreglarlo apareció el defecto de debajo: con el bloque a
null la sonda se escribe y **no se puede abrir nunca** (G325). Ninguna de las dos cosas la habría visto
un compilador.

**4. Del usuario**, en paralelo con todo: **A5**, que no depende de nada y bloquea la línea base y la
fase 8 —empezando por los cuatro reservados, que no admiten segunda oportunidad—; `docs/10` §168–170;
y, ya con un APK, los tres puntos del criterio que ningún test sustituye.

**Por qué las sondas no se cablean todavía**, que es una decisión y no un olvido: con `RetentionScheduler` sin implementar, cablear `ScheduleRetention` al cierre de una sesión escribiría filas de sondas que **nunca se disparan**. El lector no recibiría el aviso, la cita quedaría pendiente para siempre y `probes.csv` se llenaría de sondas con `notifiedAt` vacío —que es justo la señal con la que ese fichero distingue «avisó y no contestó» de «nunca avisó»—. Ensuciar la medida es peor que no tener la función.

Cuatro decisiones al abrirla, todas preguntadas porque ninguna tenía recomendación simple:

1. **`lectio.db` v8, no v7.** La fase 6 se construye en paralelo, no tiene rama en el remoto y su tabla `drill_result` (doc. 03 §2.5) espera la v7. Dos migraciones a la v7 darían dos `7.json` con `identityHash` distinto y una base que Room no abre. La v7 es suya; `retention_probe` es la v8. El coste: esta rama no puede cerrar su esquema hasta que la 6 esté fusionada.
2. **Los 6 ítems de la variante C van enteros a la ventana de 24 h**, y la de 10 minutos espera a la fase 6. Su bloque anfitrión —el 9 de doc. 07 §7.1— se fue allí con la sesión multibloque al cerrar la fase 5, así que no hay «otro bloque» tras el cual pedirla. Resuelve además que doc. 06 §7 se contradiga consigo mismo (su tabla dice «tras otro bloque» y su esbozo de código programa un retraso real de 10 minutos) y que el reparto 3+3 de doc. 10 §177d incumpla el suelo de cuatro ítems de doc. 09 G51, que el código ya aplica en `LocalHeuristicGenerator.MIN_SCORING_ITEMS`.
3. **«Borrar» (doc. 07 §9, punto 7) sale de la fase** hasta que alguien escriba qué borra. Es la única operación de la fase capaz de destruir los «meses de entrenamiento irreemplazables» de la regla 3, y ningún documento la describe. Exportar, importar, tasa de muestreo y diagnóstico sí entran.
4. **`predictError` se añade a `:engine:adaptive`.** La banda de confianza de §8.1 y de doc. 10 §125b no se puede dibujar: la covarianza de `PsychometricFit` es privada y lo único público es `sustainableWpmError`, que es el ± de una sola velocidad.

**La variante C no existe:** los doce textos del corpus traen A y B. En texto curado la retención diferida dice «sin medir» —que es lo que doc. 06 §7 ya preveía— y en texto propio se mide con preguntas generadas. Escribirla son 72 ítems y va detrás de A5.

**El entorno de la fase no compila**, y eso manda sobre el orden: el contenedor no trae SDK de Android y su red deniega `dl.google.com`, donde vive AGP. La verificación la hace el CI, y cualquier cambio de pantalla deja `verifyRoborazziDebug` en rojo porque las capturas no se pueden regrabar. Por eso las capas van al revés de lo planeado: primero lo que no es interfaz —la entidad y su DAO, `Purpose.RETENTION`, `predictError`, la recarga del corpus, la máquina de sondas y la exportación—, y el dashboard y las notificaciones al final, en una máquina con Gradle.

### Fase 8 — Experimentos y transferencia (2 semanas)
Preregistro · `ExperimentRunner` con contrapeso · los 5 experimentos base · las 6 pruebas de transferencia · informes.
**Entregable:** el instrumento que el proyecto se propuso construir: el que puede decir, con los datos de este lector, si esto le sirve o no.

**Requisito previo, y hoy no se cumple.** Cada experimento pide **24 textos curados de calidad A, nunca leídos y del mismo género** —12 sesiones por condición, dos brazos, un texto por sesión (§3.1 y doc. 06 §2.5)—, y cada ronda de transferencia pide **dos** textos curados y sin usar a las diez sesiones y **cuatro** a las veinte, uno por prueba (§4.1 y §4.2). Hoy el corpus son **doce textos de calidad B**: B porque **A5 sigue sin hacer** —un ítem que el usuario no ha revisado no es calidad A (doc. 06 §2.4)— y cuatro de los doce están **reservados para la línea base**, que los necesita vírgenes. Dicho sin rodeos: **esta fase construye el instrumento y lo prueba con un corpus de pruebas, y no puede ejecutar ni un experimento ni una prueba de transferencia medida** hasta que A5 esté hecha y el corpus crezca (doc. 10 §176d: se ejecutan **B y D**, y el corpus crece promoviendo a calidad A conjuntos revisados, concentrando la ampliación en divulgación y narrativa sencilla). Lo que la fase deja es la máquina, sus tablas y sus pantallas; lo que las llena no es código.

**Estado:** **abierta el 26-09-2026** en la rama `fase-8-experimentos`, que sale de `main` con la **fase 7 ya dentro** (PR #14, merge `f28ab93b`) y no de la rama de la fase anterior, como sí hicieron las fases 4, 6 y 7. En curso la **capa A**, los datos.

**Las decisiones de la apertura** (26-09-2026), con su origen:

1. **El experimento D compara el modo 4 contra el modo 2** (§3), no contra el 1. Resuelve la contradicción que doc. 09 §11 punto 4 dejó abierta al cerrar la fase 4: doc. 01 §2.1 definía D contra la lectura convencional y esta sección contra palabra a palabra, y preregistrar exige elegir. Gana el modo 2 porque es el que aísla la palanca —los dos presentan en el mismo sitio y con el mismo reloj, y lo único que cambia es cuántas palabras van por fijación—; contra el modo 1 cambiarían además la página, el control del ritmo y los retrocesos, y eso ya es el experimento B. La transferencia sigue siendo lo que distingue haber entrenado a leer de haber entrenado el modo grupos, y doc. 01 §2.1 se corrigió.
2. **El preregistro se bloquea al empezar** (doc. 10 §129a) **y no hay borrador**: la fila nace en «Empezar» y ni la hipótesis ni la predicción se pueden reescribir nunca. No es que se bloqueen después; es que no existe el momento en que fueran editables (doc. 09 G337).
3. **12 sesiones por condición** (§130b), **sin parada anticipada**. La **d** de ese ítem —parar cuando la diferencia supere la dispersión— habría dejado la decisión de parar en manos de lo que se está midiendo.
4. **Sin valor p** (§131b): el informe compara la diferencia con la dispersión propia entre sesiones. No hay columna de p ni de intervalo de confianza en ninguna tabla.
5. **La app no declara ganador** (§132b): pone los números y la conclusión la escribe el usuario. `conclusion` es texto libre, nulo mientras no la escriba, y **se puede reescribir**, porque es una interpretación y no una medida.
6. **No se avisa de cuál es la prueba clave** (§134c): se avisa de que es una prueba, sin decir cuál. La prueba 2 es el juez del proyecto (§4.1) y decirlo provocaría un esfuerzo extra justo en ella.
7. **Los experimentos de la v1 son B y D** (§176d). **C se retira de la v1** (26-09-2026): con el corpus del MVP no tiene fuente de datos —el par de la sesión completa lee dos trozos seguidos del mismo texto, y cada texto curado es de un solo trozo, así que el par es siempre de un texto propio con preguntas generadas y la regla de oro lo deja fuera (§3, doc. 09 §13)—, y la salida que quedaba, dos curados de la misma familia de género, está fuera del presupuesto de doc. 06 §2.5. Queda **descrito y sin poderse empezar**, igual que **E**.
8. **Un experimento vale en un solo móvil** (§14a): el preregistro congela `deviceModel`, que es lo que permite decir si todas sus sesiones se leyeron en el mismo. Mezclar dispositivos sin verificar el timing es la forma silenciosa de arruinar seis meses de datos, y la política general —marcar la discontinuidad, que existe desde la v9 (doc. 03 §5.1)— no salva un experimento hecho a medias en dos pantallas.
9. **§179c, a partir de esta fase**: queda decidido que el WPM del lector **se oculte durante los bloques de un experimento**. La recomendación de ese ítem lo decía así —**a** para la fase 1 y **c** desde la 8— y §1 da el motivo: ver la velocidad mientras se mide es una fuente de expectativa. Fuera de un experimento no cambia nada (§179a sigue valiendo). La pantalla es de la capa D: hoy no hay ningún bloque de experimento que ocultar.
10. **El WPM de los brazos con marcapasos se congela en el preregistro** (`targetWpm`). Ningún documento decía de dónde sale el «mismo WPM objetivo» que §3 pide para B y D: si lo pusiera el adaptativo, subiría a mitad del experimento y las doce sesiones de una condición no serían la misma condición.
11. **Superar la prueba del nivel 7 es**: una prueba de transferencia **número 2** —texto convencional— **medida**, con comprensión **bruta ≥ 0,80**. doc. 07 §6 pedía «1 test de transferencia superado» y **ningún documento decía qué es superarlo**. Se elige la 2 porque es la que dice si la mejora sale del formato, y el 0,80 porque es el umbral de bajada de comprensión que ya gobierna el adaptativo, en la misma escala bruta (doc. 03 §3, doc. 10 §175a): no es una cifra nueva. Superarla es lo que completa el nivel 7 y abre el 8; sin ella el 8 **no se abre y no se salta**, y el veredicto dice qué falta (doc. 07 §6).
12. **Las tolerancias de §4.2** (±0,05 de dificultad y ±10 % de longitud): si ningún texto disponible las cumple **se usa el más cercano y la fila lo dice** (`matched = false`), en vez de no hacer la prueba. Una prueba con un texto algo distinto es una comparación más débil que hay que declarar; no hacerla es perder el punto de la serie.

**Criterio de aceptación.** Esta fase tampoco lo traía, como la 7: se le pone al abrirla, en seis puntos.

1. **`ExperimentRunner` reproducible por semilla**, con el contrapeso **ABBA** de §3.1 y los textos **emparejados por dificultad dentro del género**: la misma semilla da el mismo reparto, y de cada par de dificultad uno va a cada condición.
2. **Un experimento simulado de 24 sesiones, de punta a punta con Room** y un corpus de pruebas de calidad A: la hipótesis **no se puede cambiar** después de la primera sesión, el informe **da el veredicto de la predicción** («se cumple» / «no se cumple»), y con un lector simulado **sin efecto** dice «estos datos no distinguen las dos condiciones» mientras con uno de **efecto grande** no lo dice.
3. **La ronda de transferencia** a las 10 y a las 20 sesiones, **solo con corpus de calidad A**, y la **prueba del nivel 7 superada de verdad**, con el nivel 8 abriéndose por ella y no de otra manera (decisión 11).
4. **La migración v9 → v10 con su test**, y los experimentos **en la exportación y en la restauración**, con un viaje de ida y vuelta que los recupere.
5. **En el emulador:** que «Experimentos» **se abra desde la app**, con el preregistro, el estado de «faltan textos» y la tarjeta de la prueba de transferencia. Es la lección de la fase 6 y de G293, G326: declarado no es registrado, registrado no es enlazado y enlazado no es usable.
6. **El CI entero en verde**, con `verifyRoborazziDebug`.

**Las cuatro capas**, en el orden en que se pueden escribir:

- **A — los datos (en curso).** En `:core:model`, los registros de los tres tipos y el **catálogo de los cinco experimentos como datos**, sin una sola cadena para el usuario; en `:core:database`, la **v10** con `experiment_run`, `experiment_slot` y `transfer_test` (doc. 03 §2.9), su migración, sus dos DAO y sus tests. Las tres tablas **nacen vacías y nada las escribe todavía**: la capa A no se puede usar desde la app. Las decisiones que tomó, **G334–G349** en doc. 09 §15; su única conjetura 🟦 —los 20,0 WPM efectivos de la predicción sugerida de B y C—, en doc. 01 §2.15.
- **B — el motor y `:domain`.** `ExperimentRunner` con el contrapeso ABBA y el emparejamiento por dificultad (§3.1, con `SplitMix64Random`), el preregistro como caso de uso, el informe de §3.2 —incluida la comparación de los snapshots de las sesiones del experimento, que es lo que sustituye a congelar uno (G336)—, el calendario de las pruebas de §4.1 y la regla del nivel 7.
- **C — los datos que salen.** Los **tres** ficheros que doc. 03 §5 promete y que todavía no viajan —`experiments.csv`, `slots.csv` y `transfers.csv`—, con sus cabeceras en el `schema.json` y sus variables en el diccionario; y las **tres** tablas nuevas en el volcado y en la restauración, que es lo que hace que un experimento a medias sobreviva a un cambio de móvil.
- **D — la pantalla.** `:feature:experiments` (módulo **42**), que es donde vive **toda** la prosa: el nombre, la hipótesis sugerida y la predicción **redactada desde la estructura** (G334).

**Y dos cosas que esta fase arrastra**, las dos dejadas por escrito por fases anteriores:

- **La precondición del experimento D** (doc. 09 G63 y G93): la igualdad de duración entre el modo 4 y el modo 2 al mismo WPM nominal tiene una precondición, `fit.exact`, que a mucha velocidad con grupos cortos es falsa. El análisis tiene que **recalcularla y filtrar por ella, o decir que no la filtra**. Un experimento D que mezcle bloques donde el coste fijo no cabía compara dos duraciones distintas creyendo que son la misma.
- **Qué hacer con `session_block.framePeriodNanos`** (doc. 09 §13 punto 6, G172): guarda el periodo de fotograma medido de cada fragmento y **no entra en `timingValid`**, a propósito. Esta fase decide si el análisis filtra las lecturas cuyo periodo medido se separa del declarado, o dice que no lo hace.

### Fase 9 — EPUB y LLM opcional (2 semanas)
EPUB · generador remoto con clave del usuario · promoción de conjuntos a calidad A · evaluación del LLM en dispositivo y decisión de incluirlo o no.

### Fase 10 — Eye tracking experimental (abierta)
Implementación con webcam, calibración, métricas gruesas, todo marcado como experimental.

### 8.1 Camino corto

Si hay que recortar, el mínimo que sigue siendo un entrenador honesto es **0 → 1 → 2 → 3 → 5**. Unas diez semanas a tiempo parcial. Con eso hay: lectura RSVP y ORP con timing verificado, importación de PDF, medida de comprensión con corpus curado, y adaptación de velocidad basada en comprensión. Todo lo demás es ampliación.

Lo que **no** se puede recortar sin que el proyecto deje de ser lo que dice ser: la fase 3 (sin medida de comprensión esto es un lector RSVP) y la verificación de timing de la fase 1 (sin ella, los números son decorativos).

---

## 9. Riesgos

| Riesgo | Probabilidad | Impacto | Mitigación |
|---|---|---|---|
| El corpus curado no se llega a escribir | **Alta** | **Muy alto** | Empezar en fase 2. Usar LLM para borradores + revisión humana. Reducir a 12 textos para el MVP |
| El corpus se escribe pero se agota: las medidas comparables consumen variantes nunca usadas más deprisa de lo que se escriben | Media (era alta) | **Muy alto** | Presupuesto explícito en doc. 06 §2.5, con dos experimentos (B y D), promoción a calidad A y reparto de variantes decidido (doc. 10 §176d y §177d) |
| El timing no es fiable en algún dispositivo | Media | Alto | Verificación obligatoria; marcar sesiones inválidas; avisar del ahorro de batería |
| Las preguntas heurísticas son demasiado ruidosas | **Alta** | Alto | No usarlas nunca en líneas base ni experimentos; ponderar por calidad; preferir "no medido" a medir mal |
| La conclusión experimental es "nada de esto me sirve" | Media | **Bajo** | Es un resultado válido y el proyecto está diseñado para poder darlo. La alternativa —no poder saberlo— es peor |
| Alcance excesivo, el proyecto se abandona | **Alta** | **Muy alto** | Cada fase entrega algo usable; camino corto definido; v1 propuesta en fase 5 |
| PdfBox-Android engorda o se estanca | Media | Medio | Aislado en su módulo; ComposePdf/pdfium como alternativa evaluada |
| Los ejercicios mejoran sin transferirse | **Alta** | Medio | Se mide y se dice. Es justamente lo que la app existe para detectar |

El riesgo más serio no es técnico. Es el alcance: hay aquí trabajo para muchos meses y el entusiasmo inicial rara vez llega hasta la fase 8. Por eso la fase 3 está colocada donde está — es el punto en el que la app deja de ser un juguete y empieza a decir algo cierto — y por eso el camino corto existe.
