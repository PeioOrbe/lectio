# 06 — Comprensión y retención: cuatro generadores de preguntas

> **Esta es la pieza crítica del proyecto.** Todo lo demás —RSVP, ORP, adaptativo, dashboard— depende de una única cosa: que la medida de comprensión sea buena. Si las preguntas son malas, el sistema adaptativo persigue ruido, los experimentos no concluyen nada y la velocidad efectiva es un número inventado. Un cronómetro barato con una regla mala mide mal.

---

## 1. La interfaz común

```kotlin
interface QuestionGenerator {
    val id: String
    val version: String
    val qualityTier: QualityTier            // A, B, C, D
    val requiresNetwork: Boolean
    val requiresDownload: Boolean

    suspend fun generate(
        text: String,
        segment: TextSegment,
        spec: QuestionSpec,
    ): Result<QuestionSet>

    fun canHandle(text: String, language: String): Boolean
}

data class QuestionSpec(
    val count: Int,
    val typeDistribution: Map<QuestionType, Int>,   // p. ej. {LITERAL:2, MAIN_IDEA:1, INFERENCE:2, DETAIL:1}
    val optionCount: Int = 4,
    val includeTrapQuestion: Boolean = true,
    val language: String = "es",
)

enum class QualityTier { A, B, C, D }
```

Los cuatro generadores están registrados y se eligen por **política de resolución**, no a mano:

```kotlin
/** Para qué se piden las preguntas. Determina qué generadores son admisibles. */
enum class Purpose { BASELINE, TRANSFER_TEST, EXPERIMENT, TRAINING }

class QuestionResolver(
    private val curated: CuratedGenerator,
    private val local: LocalHeuristicGenerator,
    private val remote: RemoteLlmGenerator?,
    private val onDevice: OnDeviceLlmGenerator?,
    private val cache: QuestionSetCache,
    private val settings: UserSettings,
) {
    suspend fun forSegment(
        text: String,
        seg: TextSegment,
        spec: QuestionSpec,
        purpose: Purpose,
    ): QuestionSet? = when (purpose) {
        // Medidas que hay que poder comparar entre sí: SOLO corpus curado, variante nunca usada
        // (doc. 08 §4.2). Si no queda ninguna, null: la sesión no se puede hacer como medida.
        Purpose.BASELINE, Purpose.TRANSFER_TEST, Purpose.EXPERIMENT -> curated.findUnused(seg)

        // Entrenamiento diario con texto propio: el mejor disponible, por orden de calidad.
        Purpose.TRAINING -> curated.find(seg)
            ?: cache.find(seg.contentHash)
            ?: firstSuccess(
                text, seg, spec,
                remote?.takeIf { settings.remoteLlmEnabled },      // calidad B
                local,                                             // calidad C
                onDevice?.takeIf { settings.onDeviceLlmEnabled },  // calidad D: solo si el local falla
            )
    }

    /** Prueba los generadores en orden. Un fallo (sin red, sin ítems suficientes tras la puerta de
     *  calidad) pasa al siguiente; `?:` sobre un `Result` no lo haría, porque un `Result` fallido no es null. */
    private suspend fun firstSuccess(
        text: String,
        seg: TextSegment,
        spec: QuestionSpec,
        vararg generators: QuestionGenerator?,
    ): QuestionSet? {
        for (g in generators.filterNotNull()) {
            val set = g.generate(text, seg, spec).getOrNull() ?: continue
            cache.store(seg.contentHash, set)
            return set
        }
        return null   // → "comprensión no medida" (§3.3)
    }
}
```

**Por qué el LLM en dispositivo va el último.** Es calidad D, por debajo del heurístico local (C). Mientras la evaluación del §5 no demuestre que mejora al local, solo se usa cuando el local no consigue ítems suficientes. Si la evaluación sale a su favor (doc. 10 §149), se revisan su etiqueta y su posición en la cadena, las dos a la vez.

**La regla de oro:** una línea base, un test de transferencia o un experimento **jamás** usan preguntas generadas automáticamente. La comparabilidad entre condiciones exige ítems de dificultad conocida y estable. Mezclar niveles de calidad dentro de una comparación es la forma más rápida de obtener conclusiones falsas.

---

## 2. Generador A — Corpus curado (calidad A)

El cuello de botella real del proyecto, y lo que más valor aporta.

### 2.1 Contenido

**Objetivo v1: 60 textos × 3 variantes × 6 preguntas = 1.080 ítems.** Distribución propuesta:

| Género | Textos | Palabras por texto | Fuente |
|---|---|---|---|
| Narrativa sencilla | 8 | 400–600 | Dominio público (Wikisource ES), textos propios |
| Divulgación | 10 | 500–700 | Dominio público, CC-BY (verificar cada licencia) |
| Ensayo | 6 | 600–800 | Dominio público |
| Literatura | 8 | 500–700 | Clásicos en dominio público |
| Noticias | 6 | 300–500 | Redactadas a medida (evita problemas de licencia y de actualidad) |
| Académico | 6 | 600–900 | Artículos con licencia abierta |
| Científico | 6 | 600–900 | Resúmenes CC-BY |
| Técnico | 4 | 500–700 | Documentación con licencia libre |
| Jurídico | 3 | 400–600 | BOE (texto legal, reutilizable) |
| Filosofía | 3 | 500–700 | Dominio público |

Cada texto se acompaña de **tres conjuntos de preguntas paralelos** (A, B, C) de dificultad equiparada. Esto no es un capricho: sin conjuntos paralelos no se puede volver a medir la línea base sin que el usuario recuerde las respuestas de la vez anterior. El punto 36 del encargo (transferencia, retención al día siguiente) es imposible sin ellos.

### 2.2 Formato

```json
{
  "id": "div-004",
  "title": "Cómo se forma la niebla",
  "genre": "DIVULGACION",
  "language": "es",
  "license": "CC-BY-4.0",
  "attribution": "...",
  "wordCount": 612,
  "difficultyScore": 0.41,
  "text": "...",
  "questionSets": [
    {
      "variant": "A",
      "questions": [
        {
          "id": "div-004-A-1",
          "type": "LITERAL",
          "stem": "¿Qué necesita el aire para que se forme niebla?",
          "options": ["Saturarse de vapor de agua", "Calentarse por encima de 30 °C",
                      "Moverse a gran velocidad", "Perder todas sus partículas"],
          "correctIndex": 0,
          "sourceCharStart": 210, "sourceCharEnd": 305,
          "answerableWithoutText": false
        }
      ]
    }
  ]
}
```

El campo `answerableWithoutText` se rellena **a mano** tras la prueba descrita en §2.3 y es obligatorio.

### 2.3 Control de calidad de los ítems

Cada ítem pasa tres filtros antes de entrar en el corpus:

1. **Test del conocimiento previo.** ¿Se puede responder sin leer el texto, solo con cultura general? Si sí, el ítem mide conocimiento, no comprensión lectora. Se descarta. (Una pregunta cuya respuesta es "el agua hierve a 100 °C" no sirve, por mucho que el texto lo diga.)
2. **Test de las opciones.** ¿Se puede acertar por la forma de los distractores? Patrones a evitar: la correcta más larga que las demás; distractores absurdos; "todas las anteriores"; opciones con negaciones dobles. Hay un validador automático en `tools/corpus-authoring` que detecta estos patrones por longitud y estructura y avisa.
3. **Rendimiento observado.** Tras varios usos, un ítem con proporción de acierto > 0,95 o < 0,30 se marca. El primero no discrimina, el segundo probablemente está mal formulado. Se revisa.

### 2.4 Realismo

1.080 ítems bien escritos son **muchas horas de trabajo**. (Versiones anteriores de este documento decían 360: contaban 6 preguntas por texto y olvidaban las tres variantes.) Estrategia realista por fases:

- **Fase 3 (MVP):** 12 textos × 2 variantes × 6 preguntas = 144 ítems. Suficiente para línea base y primeras sesiones.
- **Fase 5:** ampliar a 30 textos, priorizando los géneros que el usuario más usa.
- **Fase 8:** completar 60 textos, cuando ya se sepa qué géneros importan.

Se puede usar un LLM como **borrador** para redactar ítems, pero cada uno pasa revisión humana contra los tres filtros antes de entrar en el corpus con etiqueta A. Un ítem generado y no revisado **nunca es calidad A**, aunque lo haya escrito el mejor modelo del mundo: se queda con la etiqueta de quien lo generó (B, C o D, §1).

### 2.5 Presupuesto: cuántos conjuntos consume el uso real

El tamaño del corpus no se decide por cuántos ítems da tiempo a escribir, sino por cuántos **conjuntos nunca usados** piden las medidas comparables. Cálculo con las recomendaciones del doc. 10 (supuestos: 10–12 ítems por medida, es decir, dos conjuntos de 6; texto nuevo en cada prueba de transferencia y en cada sesión de experimento; un conjunto más por prueba para las preguntas a 10 min y 24 h):

| Demanda | Textos nuevos | Conjuntos |
|---|---|---|
| Línea base doble (doc. 10 §84d y §85b): 2 textos × 2 rondas | 4 | 8 |
| Transferencia hasta la sesión 20 (pruebas 1–2 cada 10, 3–4 cada 20) | 6 | 18 |
| Transferencia hasta la sesión 60 | 18 | 54 |
| **Línea base + 60 sesiones** | **22** | **62** |
| Un experimento (12 sesiones × 2 condiciones, doc. 08 §3.1) | 24 | 48 |
| Los cuatro experimentos B–E | 96 | 192 |

| Oferta | Textos | Conjuntos | Alcanza para |
|---|---|---|---|
| MVP, fase 3 (12 × 2) | 12 | 24 | Línea base y la ronda de transferencia de la sesión 10; la de la sesión 20 ya no cabe entera |
| v1, fase 8 (60 × 3) | 60 | 180 | Línea base, 60 sesiones de transferencia y **un** experimento |

Y la retención (§7) añade otro límite por texto: cuatro ventanas con variante paralela pedirían **cuatro** variantes, y el corpus prevé tres. Resuelto en doc. 10 §177d: la inmediata usa la A, las dos diferidas parten la C, la B queda para volver a medir, y la ventana de 7 días se mide solo en textos propios.

**Decidido (doc. 10 §176d):** se hacen **dos** de los cuatro experimentos en lugar de los cuatro, y el corpus crece más allá de 60 textos promoviendo a calidad A conjuntos del LLM remoto ya revisados (§4), en vez de escribir cada ítem desde cero. Con eso el presupuesto cuadra: línea base, 60 sesiones de transferencia y dos experimentos piden unos 70 textos y 158 conjuntos.

Los dos experimentos son **B** (RSVP frente a lectura convencional) y **D** (grupos frente a palabra a palabra), y eso dice qué hay que escribir:

- **La ampliación se concentra en divulgación y narrativa sencilla**, hasta unos 24 textos de cada uno. Son los géneros con los que se pueden emparejar 24 textos por dificultad dentro del mismo género, que es lo que exige `ExperimentRunner` (doc. 08 §3.1). La tabla del §2.1 reparte 60 textos entre diez géneros: sirve para entrenar y para la transferencia, pero no para un experimento.
- **Un género se queda entero fuera del entrenamiento** —el jurídico, que son tres textos y es el más ajeno— reservado para la prueba de transferencia 3, "género no entrenado" (doc. 08 §4.1). Si se entrena con él, esa prueba deja de medir lo que dice medir.
- **El experimento C no consume corpus.** Cada sesión de entrenamiento con texto curado deja una observación pareada con y sin ORP (doc. 07 §7.1), así que se analiza con lo que ya hay, como análisis exploratorio y sin preregistro.

---

## 3. Generador B — Heurístico local (calidad C)

Sin red, sin descargas, funciona con cualquier texto que el usuario importe. Es el que sostiene el día a día.

Advertencia que la app muestra con sus propias palabras: *«Estas preguntas se generan automáticamente en tu dispositivo. Miden sobre todo reconocimiento y detalle, no comprensión profunda. Para medir tu progreso de verdad, usa los textos con preguntas del corpus.»*

### 3.1 Los seis tipos que sí se pueden generar bien sin IA

**1. Cloze de palabra de contenido** (DETAIL)
Se elige un sustantivo, verbo o adjetivo relevante (no funcional), se oculta y se piden 4 opciones. Los distractores se toman del mismo texto o de la misma clase de frecuencia, con longitud parecida — si no, el distractor "canta" y se responde por la forma.

```
"La niebla se forma cuando el aire se ______ de vapor de agua."
  a) satura   b) desprende   c) aleja   d) reduce
```

**2. Verificación de frase alterada** (LITERAL)
Se toma una frase del texto y se generan tres versiones modificadas con una sola operación cada una: invertir una cifra, negar el verbo, cambiar la entidad, invertir un conector causal. El usuario elige la que aparecía tal cual. Es el generador más robusto de todos porque la alteración es controlada y mínima.

**3. Orden de acontecimientos** (CAUSAL)
Se extraen 4 frases con marcadores temporales o causales (`primero`, `después`, `entonces`, `porque`, `así que`) y se pide elegir **cuál de cuatro órdenes es el correcto**: el real y tres permutaciones que intercambian dos frases contiguas. No se pide ordenarlas libremente: así la respuesta cabe en el mismo modelo de opción múltiple que las demás (`options` + `correctIndex`, doc. 03 §2.5), y la corrección por azar sigue siendo 1/4. Ordenar libremente cuatro frases tiene un azar de 1/24, que no encaja en la fórmula. Solo se genera si hay marcadores suficientes; si no, se omite este tipo.

**4. Detección de detalle con señuelo semántico** (DETAIL)
*"¿Cuál de estos aparecía en el texto?"* con una entidad real y tres señuelos del mismo tipo semántico (personas con personas, cifras con cifras del mismo orden de magnitud, lugares con lugares). Un señuelo de tipo distinto lo delata.

**5. Idea principal por centralidad** (MAIN_IDEA)
Se aplica TextRank sobre las frases del segmento (grafo de similitud por solapamiento léxico ponderado por frecuencia inversa). La frase más central es la respuesta; los distractores son frases centrales de **otros** párrafos del mismo texto —plausibles pero no principales— o una frase periférica del mismo párrafo. Es el tipo más frágil de los seis y se marca con menor peso en la puntuación.

**6. Pregunta trampa** (control)
Una pregunta cuya respuesta correcta es *"esto no aparecía en el texto"*, con tres afirmaciones plausibles inventadas a partir del vocabulario del texto. No mide comprensión: **mide si el usuario está adivinando**. Si acierta las de contenido pero falla sistemáticamente la trampa, está reconociendo vocabulario, no entendiendo. Se registra aparte y no cuenta en el porcentaje de comprensión, pero sí aparece como aviso en el resumen.

### 3.2 Lo que NO se intenta generar sin IA

Inferencia genuina y relación causal no explícita. Un generador heurístico que intenta preguntas de inferencia produce preguntas o triviales o sin respuesta correcta. Es preferible no tener el tipo a tenerlo mal: cuando el generador local no puede cubrir la distribución pedida, **rellena con los tipos que sí domina y lo declara** en el resumen (*"sin preguntas de inferencia: generación local"*).

### 3.3 Puerta de calidad

Todo ítem generado pasa por `QuestionQualityGate` antes de mostrarse:

```kotlin
object QuestionQualityGate {
    fun accept(q: Question, text: String): Boolean {
        if (q.options.distinct().size != q.options.size) return false          // duplicados
        val lens = q.options.map { it.length }
        if (lens[q.correctIndex] > lens.filterIndexed { i, _ -> i != q.correctIndex }
                .max() * 1.6) return false                                      // la correcta destaca
        if (q.stem.length < 15) return false
        if (q.options.any { it.length < 2 }) return false
        if (stemContainsAnswerVerbatim(q)) return false                         // se responde sola
        return true
    }
}
```

Si tras el filtro no quedan ítems suficientes, el bloque se marca **"comprensión no medida"** en lugar de mostrar preguntas malas. Una sesión sin medida es honesta; una sesión con medida falsa envenena el modelo adaptativo durante semanas.

---

## 4. Generador C — LLM remoto con clave del usuario (calidad B, opcional)

Desactivado por defecto. Vive en `:qgen:remote`, **el único módulo que declara el permiso `INTERNET`**.

- La clave se cifra con una clave AES no exportable del Android Keystore y se guarda en DataStore (doc. 02 §1.2). No se usa `EncryptedSharedPreferences`, obsoleta desde 2025.
- Antes de la primera llamada, un diálogo dice sin rodeos: *«El texto que estás leyendo se enviará a [proveedor] para generar preguntas. No lo actives con documentos confidenciales.»* Hay que confirmar explícitamente.
- Se envía el **segmento**, no el documento entero: menos exposición y respuestas mejores.
- Las preguntas se **cachean por el hash del segmento** (`TextSegment.contentHash`): un segmento se envía una sola vez en la vida.
- Salida forzada a JSON con esquema, validada contra el mismo `QuestionQualityGate` que el generador local. Un LLM también escribe distractores absurdos.
- Etiqueta **B**, no A: mejor que lo heurístico, no equivalente a lo revisado a mano. Y aun así, sigue sin usarse en líneas base ni experimentos (§1).
- Función de promoción: el usuario puede revisar un conjunto generado y marcarlo como verificado; entonces pasa a calidad A y se puede usar en medidas comparables. Ese es el camino práctico para ampliar el corpus sin escribirlo todo desde cero.

---

## 5. Generador D — LLM en el dispositivo (calidad D, experimental)

MediaPipe LLM Inference (`com.google.mediapipe:tasks-genai`) con un modelo pequeño cuantizado a int4.

| Aspecto | Realidad |
|---|---|
| Tamaño | Cientos de MB. Módulo de entrega diferida (Play Feature Delivery), nunca en la descarga inicial |
| Requisitos | Va justo en gama media; necesita RAM y aceleración disponibles |
| Calidad en español | Irregular con modelos pequeños. Hay que esperar preguntas mal formuladas con cierta frecuencia |
| Latencia | Segundos por conjunto. Se genera **durante la lectura**, en segundo plano, para que al terminar ya esté listo |
| Etiqueta | **D**. Pasa por `QuestionQualityGate` igual que los demás, con umbrales más estrictos |

Se incluye porque satisface la combinación "sin servidor + mejor que heurístico" que ningún otro generador cubre, y porque el módulo es opcional y aislado: si resulta decepcionante, se retira sin tocar nada más. Antes de invertir tiempo aquí, conviene medir cuánto mejora realmente sobre el generador local en 20 textos reales. Si la mejora es marginal, no vale los megabytes.

---

## 6. Los seis tipos de pregunta y su puntuación

| Tipo | Qué mide | Peso por defecto | Generadores que lo cubren |
|---|---|---|---|
| `LITERAL` | Información explícita | 1,0 | A, B, C, D |
| `MAIN_IDEA` | Idea central | 1,5 | A, C, D · B con reservas |
| `INFERENCE` | Deducción no explícita | 1,5 | A, C, D |
| `CAUSAL` | Relación causa-efecto | 1,3 | A, C, D · B parcial |
| `DETAIL` | Detalle concreto | 0,8 | A, B, C, D |
| `RETENTION` | Información de antes en el texto | 1,2 | A, C |

```
comprensión = Σ(peso_i · acierto_i) / Σ(peso_i)
```

Y la versión corregida por azar (doc. 04 §7.1) es la que alimenta el modelo adaptativo.

**El peso mayor para idea principal e inferencia es deliberado.** Responde a "no reducir la comprensión a reconocimiento de palabras": si literal y detalle pesaran igual, un usuario podría mantener un 90 % reconociendo vocabulario a 700 WPM sin haber entendido el argumento. Los pesos son configurables y se guardan por sesión.

---

## 7. Retención

Cuatro ventanas, con generadores distintos según lo que se pueda permitir cada una:

Reparto de variantes decidido en doc. 10 §177d: la inmediata usa la A, las dos diferidas parten la C en dos mitades de 3 ítems, y la B se reserva para volver a medir el mismo texto (línea base doble y pruebas de transferencia). Los 7 días se miden solo en textos propios, donde valen preguntas generadas y no hay que gastar variantes curadas.

| Ventana | Cuándo | Cómo | Notificación |
|---|---|---|---|
| Inmediata | Al terminar el bloque | Conjunto principal, variante A | — |
| 10 minutos | Tras otro bloque de la misma sesión | Primeros 3 ítems de la variante C | — |
| 24 horas | Al día siguiente | Otros 3 ítems de la variante C | WorkManager + notificación |
| 7 días | Una semana después | Solo en textos propios, con preguntas generadas (3–4 ítems) | WorkManager + notificación |

```kotlin
class RetentionScheduler(private val workManager: WorkManager) {
    fun schedule(sessionId: String, bucket: DelayBucket) {
        val delay = when (bucket) {
            MIN_10 -> 10.minutes; HOURS_24 -> 24.hours; DAYS_7 -> 7.days
            else -> return
        }
        workManager.enqueueUniqueWork(
            "retention-$sessionId-$bucket", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<RetentionProbeWorker>()
                .setInitialDelay(delay.toJavaDuration())
                .setInputData(workDataOf("sessionId" to sessionId, "bucket" to bucket.name))
                .build()
        )
    }
}
```

Detalles que hacen que esto funcione o no:

- **Las variantes paralelas son obligatorias.** Repetir las mismas preguntas a las 24 h mide memoria de la prueba, no del texto. Por eso el corpus lleva tres conjuntos por texto (§2.1), repartidos como dice la tabla.
- **Ventana de gracia.** Una prueba de 24 h respondida a las 40 h se registra con su retraso real y se agrupa aparte. El retraso efectivo se guarda siempre, no el nominal.
- **Sin castigo por saltarla.** Una prueba no respondida queda `completedAt = null` y no cuenta como fallo. Convertir la retención en una racha que hay que mantener es la forma segura de que el usuario responda sin leer.
- La retención a 7 días es la medida más valiosa del sistema y la que menos apps tienen. Es también la más fácil de ignorar: la app la pide una vez y no insiste.

---

## 8. Ejercicios de retentiva independientes del texto

Además de las pruebas ligadas a la lectura, los ejercicios del punto 13 del encargo:

| Ejercicio | Procedimiento | Qué devuelve |
|---|---|---|
| Frase relámpago | Frase durante X ms → se oculta → *"¿qué ocurrió?"* con 4 opciones | Umbral de ms al 80 % |
| Recuerdo de grupo | `perro gato mesa ventana árbol` durante 200 ms → *"¿qué palabras recuerdas?"* | Nº de palabras recordadas |
| Recuento de repeticiones | Serie de palabras → *"¿cuál apareció tres veces?"* | Aciertos y tiempo |
| Párrafo relámpago | Párrafo breve → literal + inferencial + detalle + idea principal | Perfil por tipo |

El último es el puente entre los ejercicios de memoria y la comprensión lectora, y su perfil por tipo de pregunta es informativo por sí solo: un usuario que acierta el detalle y falla la idea principal tiene un problema distinto del que falla el detalle y acierta la idea principal. El dashboard muestra ese perfil como radar de cuatro ejes.

---

## 9. Riesgo principal y cómo se mitiga

**El riesgo:** que la comprensión medida sea tan ruidosa que el sistema adaptativo persiga fantasmas.

Con 6 ítems, la resolución es del 16,7 % por ítem. Una diferencia real del 5 % entre dos velocidades es invisible.

Mitigaciones, en orden de eficacia:

1. **Agregar entre sesiones, no decidir dentro de una.** El modelo psicométrico (doc. 04 §6.2) usa las últimas 40 observaciones, no la última.
2. **Más ítems cuando importa.** Las sesiones de línea base, transferencia y experimento usan 10–12 ítems, no 6.
3. **Ponderar por calidad del generador.** Una observación de calidad C entra en el ajuste con menos peso que una de calidad A.
4. **Descartar sesiones sospechosas.** Tiempo de respuesta muy bajo, trampa fallada, `timingValid = false` o `extractionQualityLow = true` → la observación no entra en el modelo.
5. **Decir la incertidumbre.** El dashboard muestra la velocidad sostenible con banda de confianza. Cuando la banda es de ±90 WPM, el usuario ve que aún no se sabe, en lugar de creer un número falsamente preciso.

Esa última es la mitigación que más se parece a honestidad: **la app prefiere decir "todavía no lo sé" antes que inventarse una cifra bonita**.
