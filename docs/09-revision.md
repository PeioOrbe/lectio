# 09 — Informe de revisión de los documentos 00–08

> Revisión realizada el 17 de septiembre de 2026 sobre los nueve documentos de diseño.
> **Segunda revisión**, el mismo día, sobre los doce documentos (00–11): §7.
> **Fase 1** (18 y 19 de septiembre): los huecos que el desarrollo encontró y resolvió, §8.
> Método: lectura completa más comprobación automática de firmas de función, símbolos referenciados, campos del modelo de datos, sumas aritméticas, referencias cruzadas entre documentos y coherencia del bloque de referencias bibliográficas.

---

## 1. Resumen

| | |
|---|---|
| Documentos revisados | 9 (~26.000 palabras) |
| **Errores encontrados y corregidos** | **13** |
| **Huecos abiertos que conviene cerrar** | **7** |
| Referencias cruzadas entre documentos | 100 % válidas |
| Referencias bibliográficas | 16, todas localizadas en fuentes públicas |
| Cobertura de los 20 entregables del encargo | completa |

El diseño se sostiene. Lo que falló fue sobre todo **coherencia entre documentos**: cosas prometidas en un documento que el modelo de datos de otro no soportaba. Es el fallo típico cuando se escribe una especificación por partes, y es exactamente lo que habría reventado en la fase 3 del desarrollo, cuando ya hubiera código escrito encima.

---

## 2. Errores corregidos

### 2.1 El motor usaba campos que no existían

| | |
|---|---|
| **Dónde** | doc. 04 §1 y §2.2 |
| **Qué pasaba** | `durationMillis()` leía `token.isSentenceStart` y `token.isRare`, pero la clase `Token` declaraba ni uno ni otro. |
| **Por qué importaba** | Son los dos factores que distinguen el modo natural del constante: sin el primero no hay factor de posición en la frase, sin el segundo no hay tiempo extra para palabras raras. El modo natural habría quedado a medias sin que nadie se diera cuenta hasta escribir el código. |
| **Corregido** | Ambos campos añadidos a `Token`, con `isRare` apuntando a la lista de frecuencias del §5.2. |

### 2.2 `chunk()` tenía dos firmas incompatibles

| | |
|---|---|
| **Dónde** | doc. 04 §4.2 (5 parámetros) frente a doc. 08 §6.2 (2 parámetros) |
| **Qué pasaba** | El test de propiedad llamaba a una función que no era la que estaba especificada. |
| **Por qué importaba** | Un test que no compila contra la API real no prueba nada, y esa invariante —que ningún grupo parta una palabra— es la más importante del agrupador. |
| **Corregido** | La función suelta pasa a ser la clase `Chunker(config, widthOf)` con `ChunkConfig`. El test se reescribió contra esa API. De paso se añadió `reconstruct()`, que se invocaba y no estaba definida. |

### 2.3 Cuatro métricas prometidas que el modelo de datos no podía guardar

| Prometido en | Qué prometía | Faltaba en |
|---|---|---|
| doc. 04 §7.3 | Sílabas por minuto como métrica estable entre lenguas | `SessionEntity` |
| doc. 05 §7 y doc. 06 §9 | Marcar las sesiones de texto mal extraído para excluirlas del análisis | `SessionEntity` |
| doc. 04 §3.2 | Registrar cuándo el ancla ORP se desplazó porque la palabra no cabía | `PresentationSampleEntity` |
| doc. 05 §2.1 | Marcar el texto obtenido por OCR como de calidad reducida | `TextEntity` |

**Por qué importaba:** las cuatro son metadatos de validez. Una app que promete excluir del análisis las sesiones dudosas y luego no guarda el campo que las identifica no está excluyendo nada. Este era el grupo de errores más serio.

**Corregido:** añadidos `syllablesPresented`, `extractionQualityLow` y `excludedFromAnalysis` a `SessionEntity`; `anchorRelaxed` a `PresentationSampleEntity`; `ocrUsed` y `extractionQuality` a `TextEntity`.

### 2.4 El marcapasos de la lectura convencional no quedaba registrado

| | |
|---|---|
| **Dónde** | doc. 07 §2.4 lo describe, `SessionConfigSnapshot` no lo recogía |
| **Por qué importaba** | El marcapasos cambia la naturaleza de la condición de control. Una sesión de lectura convencional **con** marcapasos y otra **sin** él no son la misma condición, y todos los experimentos del doc. 08 comparan contra esa condición. Sin el campo, el histórico mezclaría dos cosas distintas para siempre. |
| **Corregido** | `pacerEnabled` y `pacerWpm` añadidos al snapshot, más `timingSampleRate`, que determina qué se puede auditar después de la sesión. |

### 2.5 `QuestionResolver` no podía compilar

| | |
|---|---|
| **Dónde** | doc. 06 §1 |
| **Qué pasaba** | El constructor recibía `List<QuestionGenerator>` y el cuerpo usaba `curated`, `cache`, `local`, `remote` y `onDevice`, que no existían. `Purpose` tampoco estaba definido. |
| **Por qué importaba** | Esta clase implementa la regla de oro del proyecto —que las medidas comparables solo usen corpus curado—. Es la pieza que más importa que esté bien especificada. |
| **Corregido** | Constructor con los cinco generadores tipados (remoto y on-device anulables), `Purpose` definido como enum, y llamadas con argumentos reales. |

### 2.6 Errores menores

| Qué | Dónde | Corregido |
|---|---|---|
| La sesión "de 25 min" sumaba 27 | doc. 07 §7.1 | Título cambiado a 27 min (dentro del rango 20–30 pedido) |
| El modo de exploración se llamaba "modo 10" en el texto y "+" en la tabla | doc. 07 §3 | Numerado como 10 en ambos sitios |
| Un libro no puede cambiar de género entre capítulos | doc. 03 §2.1 | `genreOverride` y `syllableCount` añadidos a `TextSegmentEntity` |
| `SpanishSyllables.isPlausible` se invoca en doc. 05 §3.4 sin definirse | doc. 04/05 | **Abierto**: es una función real que hay que escribir (validar que una cadena produce una secuencia silábica legal en español). Queda anotada como tarea de la fase 2 |

### 2.7 Una afirmación que estaba de más

| | |
|---|---|
| **Dónde** | doc. 01 §1, punto 3 |
| **Qué decía** | "El español necesita **más** palabras que el inglés para el mismo contenido" — enunciado como hecho, sin referencia. |
| **Por qué importaba** | En el documento cuya razón de ser es distinguir hecho de hipótesis, una afirmación sin respaldo es peor que en cualquier otro sitio. La expansión del español respecto al inglés es real y conocida en localización, pero las cifras que circulan se refieren sobre todo a **caracteres**, no a palabras, y el factor exacto depende del tipo de texto. |
| **Corregido** | Reetiquetada como 🟦 hipótesis operativa, con el matiz sobre caracteres frente a palabras y la indicación de que el propio usuario podrá estimar su factor si algún día entrena en dos lenguas. |

---

## 3. Un hueco temático que había que tapar: la subvocalización

No es un error de coherencia, es una ausencia. **No se mencionaba en ningún sitio**, y es el argumento más repetido de toda la tradición de la lectura rápida: "la voz interior te limita a 250 palabras por minuto, elimínala y volarás".

Un documento que se propone separar lo demostrado de lo prometido y **no dice nada** sobre la afirmación estrella del género tiene un agujero justo donde más se nota. Peor aún: la ausencia se leería como despiste, no como decisión.

Añadido como **doc. 01 §2.8**, con la posición del proyecto por escrito: la app **no incluirá ejercicios para eliminar la subvocalización**, porque la codificación fonológica participa en el reconocimiento de palabras y en el mantenimiento en memoria de trabajo, y no hay base para prometer que suprimirla salga gratis. Lo que sí se hará es medirla de forma barata —una pregunta de 0 a 10 al final de las sesiones RSVP— y ver si correlaciona con la comprensión. Campo `subvocalization` añadido a `FatigueReportEntity`.

Es la clase de decisión que conviene dejar escrita: dentro de seis meses, alguien (tú mismo) se preguntará por qué no hay un módulo antisubvocalización, y la respuesta estará ahí.

---

## 4. Huecos abiertos (no corregidos, requieren decisión)

Estos no los he cerrado porque implican elegir, y la elección es tuya. Todos aparecen en el cuestionario del documento 10.

> **Estado al 20-09-2026:** H1–H7 están cerrados. H6 se cerró al abrir la fase 2 con la definición de doc. 04 §1.1.

| # | Hueco | Por qué importa | Cómo se cerró |
|---|---|---|---|
| ~~H1~~ | **Copias de seguridad automáticas.** Solo hay exportación manual. | Los datos son meses de entrenamiento y son irreemplazables. Un móvil perdido borra el proyecto entero. | §23b+d y §24c: Auto Backup más exportación diaria. Especificado en doc. 03 §5.1 |
| ~~H2~~ | **Orientación de pantalla.** No se decide si el lector es vertical, horizontal o ambas. | Afecta al ancho disponible, y el ancho determina cuántas palabras caben por grupo y si el modo columnas es viable. Es una decisión estructural, no cosmética. | §8a y §9a: solo vertical, bloqueada durante el bloque. Doc. 07 §2 y §4.1 |
| ~~H3~~ | **Tablets y plegables.** Sin tratamiento. | Un plegable cambia de ancho a mitad de sesión. ¿Se pausa? ¿Se recalcula la maquetación? ¿Se invalida el bloque? | §10b (interfaz escalada) y §11b (el cambio de ancho se trata como un giro) |
| ~~H4~~ | **Onboarding y primera sesión.** No especificado. | Medir la línea base tiene que ser lo primero que ocurra, antes de cualquier entrenamiento. Si el usuario entrena tres días y luego mide su basal, ha perdido la referencia para siempre. Es el hueco más urgente de los siete. | §83b (línea base obligatoria antes de entrenar) y §84d (dos textos de géneros distintos con 10 preguntas, más un ejercicio de campo visual y uno de procesamiento) |
| ~~H5~~ | **Cambio de dispositivo.** Se guarda `deviceModel` y se advierte de que los experimentos entre dispositivos no son comparables, pero no hay procedimiento. | ¿Se recalibra? ¿Se marca una discontinuidad en las series? ¿Se empieza de cero ese bucket? | §25d: discontinuidad marcada y propuesta de remedir la línea base. Doc. 03 §5.1 |
| ~~H6~~ | **Función `SpanishSyllables.isPlausible`.** Invocada, no especificada. | Es la que decide si unir `concen-` + `tración`. Hay que definir qué es una secuencia silábica legal en español. | Definición aprobada el 19-09-2026 (doc. 10, decisiones de la fase 2): letras del español, una tilde, sin tres letras iguales, `qu` + e/i, `gü` + e/i, y ataque, núcleo y coda válidos sílaba a sílaba. Doc. 04 §1.1; implementada en la fase 2 |
| ~~H7~~ | **Qué pasa con una sesión interrumpida.** `completed = false`, pero nada más. | Una llamada a mitad de bloque, la pantalla que se apaga, la app en segundo plano. Es lo que más ocurre en un móvil y no está tratado. | §103b+d (retomable 30 min, después incompleta y fuera de las estadísticas) y §104b (pausa automática con cuenta atrás al volver) |

---

## 5. Lo que se verificó y está bien

- **Referencias cruzadas**: las 40 y pico referencias del tipo "doc. 04 §6.2" apuntan a secciones que existen. Comprobado automáticamente.
- **Referencias bibliográficas**: las 16 entradas se corresponden con trabajos localizados en fuentes públicas, y todas las citadas en el cuerpo están en la lista. Sigue en pie la recomendación del propio doc. 01: contrastar cada una contra el artículo original antes de publicar la app, porque los datos numéricos proceden de resúmenes y páginas de editorial.
- **Etiquetado de Campayo**: todas las menciones van acompañadas de 🟨, "propone", "según el método" o contexto explicativo equivalente. Ninguna se presenta como hallazgo científico.
- **Aritmética**: los pesos de `difficultyScore` suman 1,00; la sesión corta suma 8 minutos exactos; el ajuste psicométrico del doc. 04 §6.2 se recalculó numéricamente y ahora es el correcto (`A = 0,946`, `w50 = 477`, `s = 26,4`, sostenible 420 WPM).
- **Cobertura**: los 20 entregables de la PARTE 37 y los 15 puntos del MVP están asignados a documento y a fase.
- **Bloques de código**: todos cerrados, sin markdown roto.

---

## 6. Veredicto

El diseño es implementable. Los trece errores eran del tipo que no se ve leyendo —firmas que no cuadran, campos que faltan— y que aparecen en cuanto alguien escribe la primera línea de Kotlin. Encontrarlos ahora cuesta una tarde; encontrarlos en la fase 3 cuesta reescribir el modelo de datos con sesiones ya guardadas dentro.

Lo que más me preocupa del conjunto no es ningún error concreto, sino **H4**: no hay especificación de la primera sesión. Todo el edificio experimental descansa sobre una línea base bien medida, y la línea base solo se puede medir una vez, antes de entrenar. Si eso se improvisa, el resto del proyecto pierde su punto de referencia.

---

## 7. Segunda revisión (documentos 00–11)

> Método: lectura completa; simulación numérica del planificador del doc. 02 §2.3 y de los algoritmos del doc. 04 (normalización, cuantización a 60/90/120 Hz, escalera); prueba del patrón de `ForbiddenClaimsTest` con `java.util.regex`; prueba de los hooks del doc. 11 con entradas como las de Claude Code y rutas de Windows; contraste con la documentación oficial de Claude Code (hooks) y de AndroidX (security-crypto).

La primera revisión encontró sobre todo incoherencias entre documentos. Esta encontró además errores que **harían medir mal a la app sin que fallara ningún test**, que es el peor fallo posible en un instrumento.

### 7.1 Errores de medida (corregidos)

| # | Dónde | Qué pasaba | Corregido |
|---|---|---|---|
| S1 | doc. 02 §2.3 | Se redondeaba **cada duración** a fotogramas y luego se sumaban, así que el error se acumulaba. A 60 Hz, 500 y 550 WPM se presentaban ambos a 514 reales, y 800 a 720 (−10 %). El jitter, medido palabra a palabra, no lo detectaba: 7,6 ms por palabra frente a un umbral de 25 ms. El esbozo de `RsvpSurface` además reiniciaba el bloque al reanudar una pausa y no registraba el primer ítem | Se redondean **instantes absolutos**: el error queda por debajo de ½ fotograma y el WPM del bloque se desvía menos de un 0,1 % (simulado a 60, 90 y 120 Hz). El jitter se mide sobre instantes y contra el nominal sin cuantizar |
| S2 | doc. 04 §2.2–2.4 | Con el tope absoluto `maxMs = 400`, cualquier velocidad por debajo de 150 WPM era imposible, y el test de propiedad (100–900 WPM) no podía pasar. Tres pasadas de reescalado no garantizaban converger, y redondear a milisegundos enteros añadía hasta un 0,7 % por palabra | Tope relativo (`maxFactor = 3 × base`), duraciones en `Double`, factor de escala por bisección. El test de propiedad se aplica también a la línea temporal cuantizada |
| S3 | doc. 04 §6.1 | La escalera trataba el bloque como un ensayo binario ("comprensión ≥ 0,85"). Con 6 preguntas eso es 6 de 6, y convergía al 97 % de acierto por pregunta; con 3, al 95 % | Cada pregunta es un ensayo. Converge a 0,85 con 3 y con 6 preguntas (simulado) |
| S4 | docs 00 y 06 §2 | El corpus v1 se anunciaba como 360 ítems; con tres variantes por texto son 1.080. Y la demanda de variantes nunca usadas lo agota antes de llegar a los experimentos | Aritmética corregida; presupuesto explícito en doc. 06 §2.5. La decisión queda abierta (H9, H10) |
| S5 | doc. 08 §6.2, doc. 11 §7 | El patrón de `ForbiddenClaimsTest` coincidía con el aviso obligatorio «No amplían tu campo visual» (doc. 07 §4): el build habría fallado precisamente con el copy honesto | Exclusión de negaciones (probada con `java.util.regex`) y lista explícita de excepciones con motivo |

### 7.2 Modelo de datos y código (corregidos)

| Dónde | Qué pasaba | Corregido |
|---|---|---|
| doc. 03 §2.4–2.5, doc. 07 §7.1 | Las respuestas iban por sesión, no por bloque, así que no se podía separar la comprensión de RSVP con y sin ORP que muestra el resumen, ni alimentar la escalera. La sesión tampoco tenía preguntas después de esos dos bloques, y el par se anunciaba como observación del experimento C aunque use preguntas no curadas | `blockId` en `AnswerEntity`, comprensión por bloque y 3 ítems al final de los bloques 4 y 5. El par solo entra en el experimento C con textos curados |
| doc. 03 §2.3 y §3 | `SessionConfigSnapshot` no guardaba lo que el propio doc. 03 dice que viaja congelado: umbrales del adaptativo, pesos de las preguntas, `ChunkTiming` y su coste fijo, semilla del ORP A/B, fijaciones por línea y la mayoría de `NaturalParams`. `long_word_factor` se describía como "ms por carácter" cuando es un peso adimensional | Campos añadidos al snapshot y a `UserSettings`, con los parámetros naturales en un mensaje `NaturalTiming` |
| doc. 04 §6.3 | `fallbackAdjust` leía `state.lastComprehension`, que no existía | Campo añadido a `AdaptiveStateEntity`; los umbrales se leen del snapshot de la sesión |
| doc. 04 §6.4 | En `fatigueCap`, la rama "no subir" devolvía lo mismo que "vía libre", "frenar" dejaba pasar subidas y una lista vacía daba NaN | Recibe `currentWpm` y limita contra ella |
| doc. 06 §1 | `QuestionResolver` seguía sin compilar, aunque §2.5 lo daba por corregido: llamaba a `generate` con 1 argumento de 3, usaba `?:` sobre un `Result` (un fallo nunca pasaba al siguiente generador) y probaba la calidad D antes que la B. La caché usaba el hash del texto entero, que devolvería preguntas de otro capítulo | Reescrito con `firstSuccess`, orden por calidad y hash de segmento (`TextSegment.contentHash`) |
| docs 03, 06 §2.4 y §4, 11 §11 | Las calidades tenían dos definiciones: B = "LLM revisado" (doc. 03) y B = LLM remoto sin revisar (doc. 06 §4), y "generado y no revisado es D" contradecía lo segundo | A = revisado por una persona; B = LLM remoto; C = heurístico; D = LLM en dispositivo. Lo no revisado nunca es A |
| doc. 06 §3.1 | La pregunta de ordenar acontecimientos no cabía en `options` + `correctIndex`, y su azar (1/24) no encaja en la corrección por azar | Se elige entre cuatro órdenes candidatos |
| doc. 04 §3.1 y §4.2 | `Proportional` lanzaba una excepción con la cadena vacía. En `Chunker`, una palabra más ancha que `maxPx` dejaba el final inalcanzable y devolvía rangos basura; `overflowPenalty` estaba declarado y no se usaba; `maxSpan = 12` frente a las 2–6 palabras del modo 4 | Corregidos. `maxSpan = 6` en el modo 4 y nº de palabras de la línea en §4.4 |
| doc. 02 §1.2, doc. 06 §4 | `EncryptedSharedPreferences`: toda `androidx.security:security-crypto` está obsoleta desde la 1.1.0 (julio de 2025) | Clave AES no exportable del Android Keystore y DataStore |
| doc. 03 §2.8 | Las medidas de campo visual obtenidas con distinto método de distancia "no se comparan" (doc. 04 §8), pero no se guardaba qué método se usó | `eyeDistanceMethod` en `DrillResultEntity` |

### 7.3 Configuración de Claude Code (doc. 11, corregida)

- **No bloqueaban.** Los guardianes estaban en `PostToolUse`, donde `exit 2` no bloquea porque el fichero ya está escrito. Pasan a `PreToolUse` y revisan el contenido propuesto.
- **No coincidían en Windows.** Allí `file_path` llega con barras invertidas, así que `*/engine/*` no coincidía nunca. Los scripts normalizan la ruta.
- **Falsos negativos.** `printf | grep -q` con `pipefail` podía dejar pasar coincidencias, y `[íi]` deja de funcionar con configuraciones regionales que no son UTF-8. Ahora se usan here-strings y alternancias.
- **Fallaban sin avisar sin `jq`.** Ahora bloquean con un mensaje claro, y los requisitos previos están en §12.
- **Scripts inconsistentes.** El árbol del §2 listaba `guard-migrations.sh`, que nunca se definía, y omitía `guard-engine.sh`, que `settings.json` sí usaba. `rules/tests.md` estaba listado sin contenido. Ahora los dos scripts y `tests.md` están definidos.
- **Pruebas.** Los cuatro scripts pasan 13 de 13 casos: rutas de Windows, `Write` y `Edit`, afirmaciones negadas y excepciones. Sin `jq`, bloquean.

### 7.4 Menores (corregidos)

- "25 min" en doc. 03 §2.4 y doc. 08 fase 6: la primera revisión solo lo cambió en doc. 07.
- "Nueve modos" con diez filas (doc. 00 §5, doc. 07 §3).
- doc. 10 §8 citaba el hueco H4; la orientación es H2.
- `roborazziVerify` → `verifyRoborazziDebug` (doc. 02 §6).
- `cui-dad` en doc. 04 §1.1 frente a `cuidado` en doc. 08; faltaba `ahí` en el test.
- Recuento de documentos: "00–10", "00–09" y "once" donde son doce (docs 10 y 11).
- `MetricsProperties`: "efectiva = 0 en el nivel de azar" no vale para `linear_v1`.

### 7.5 Huecos abiertos nuevos (requieren decisión)

| # | Hueco | Dónde se decide |
|---|---|---|
| ~~H8~~ | Escala, bruta o corregida, de los umbrales de comprensión | **Cerrado**: §175a. Umbrales en bruta; la curva se ajusta sobre corregida y convierte el objetivo (doc. 04 §6.2) |
| ~~H9~~ | Presupuesto del corpus frente a la demanda de variantes nunca usadas | **Cerrado**: §176d. Dos experimentos (B y D), promoción a calidad A, ampliación concentrada en divulgación y narrativa sencilla y un género reservado sin entrenar (doc. 06 §2.5) |
| ~~H10~~ | Variantes para las cuatro ventanas de retención | **Cerrado**: §177d. A inmediata, C partida entre 10 min y 24 h, B reservada, 7 días solo en textos propios (doc. 06 §7) |
| ~~H11~~ | Niveles que mueven varias palancas a la vez | **Cerrado**: §178a. Tabla nueva en doc. 07 §6, una palanca por nivel y WPM en manos del adaptativo |
| ~~H12~~ | Alcance de P1: ¿cuentan el WPM del lector y el de los controles? | **Cerrado** (17-09-2026): doc. 10 §179a. P1 vale para resultados; el WPM de lector, controles y ajustes puede verse solo |
| ~~H13~~ | Contradicción entre doc. 10 (aplicar la recomendación) y doc. 11 (preguntar) | **Cerrado** (17-09-2026): doc. 10 §180c. Se aplica la recomendación a lo no marcado y se pregunta por 🔴, 🟠 y recomendaciones compuestas o ausentes |

Con las respuestas del 17-09-2026 quedaba abierto **H6**, que se cerró al abrir la fase 2 (19-09-2026) con la definición de doc. 04 §1.1. Fuera de los huecos siguen sin responder las dos preguntas personales del doc. 10 §169 y §170, que nadie más puede contestar.

**Estado al 20-09-2026:** ningún hueco H sigue abierto. Los que aparecieron al escribir el código llevan su propio índice: G1–G25 en §8 (fase 1) y G26–G47 en §9 (fase 2), cada uno con el documento donde quedó escrito. Lo que sigue sin decidir, y no es un hueco H, está al final de esas dos secciones y, por orden de urgencia, en doc. 08 §8.

---

## 8. Huecos resueltos en la fase 1

> Cerrada el 19-09-2026. Los huecos G aparecieron al escribir el código: la especificación no decía nada, o decía algo que no se podía implementar tal cual. Se resolvieron por propuesta (G1–G8, G12 y G13), en las dos revisiones de los motores (G9–G11 y G14), en la revisión adversarial del lector, el dominio y los motores (G15–G22), al probar el bloque de calibración en el emulador (G23 y G24) y en una segunda revisión adversarial (G25). Llevan su marca, «(G1, fase 1)» o parecida, en los documentos donde quedaron escritos.

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G1 | El bloque sigue siendo la unidad del plan. Cambiar el WPM abre un **segmento** dentro del bloque (`block_segment`), no otro bloque, y la línea temporal se reconstruye en cada salto. Muestras y eventos llevan `segmentIndex` y sus instantes cuentan desde el inicio del segmento. `wordsPresented` cuenta palabras distintas | doc. 02 §2.3; doc. 03 §2.4; doc. 07 §2.7 y §7 |
| G2 | En modo natural, la pausa de fin de frase o de párrafo es un ítem propio, con punto de fijación (doc. 10 §37c) o raya (§36b); coma y punto y coma alargan la palabra. En modo constante solo hay pausa de párrafo, de una duración base. La renormalización tiene un tope de `1000·L/(L+1)` WPM con L palabras por frase (500 con diálogo de una palabra, 857 con 6); por encima se muestra el WPM que resulta | doc. 04 §2.2 y §2.3 |
| G3 | `SpanishSyllables` también parte en sílabas; una palabra partida reparte su duración entre los trozos por caracteres | doc. 04 §1.1 y §2.2 |
| G4 | El snapshot congela también la estrategia ORP configurable, el par A/B (alterna por frase), `lexiconId`, el tema del lector y `numberExtraMillis`; cada muestra guarda `orpStrategyId`. El brazo de cada frase sale del índice de frase y de `orpAbSeed`, no del orden de presentación | doc. 03 §2.3 y §3; doc. 04 §3.1 |
| G5 | La sesión guarda `powerSaveActive`: con el ahorro de batería activo, aviso antes de leer y la sesión queda fuera de los análisis | doc. 03 §2.3; doc. 02 §2.3 |
| G6 | El texto pegado es un `TextEntity` con `source = PASTED`, métricas de `:engine:difficulty` y el género que elige el usuario al pegar | doc. 03 §2.1; doc. 07 §8 |
| G7 | `profileId = "local"` hasta que exista el perfil (fase 5) | doc. 03 §2.3 |
| G8 | Mientras dura el lector, la app pide el modo de pantalla de mayor refresco a la misma resolución y no lo cambia | doc. 02 §2.3 |
| G9 | Fin de frase: ningún signo cierra si sigue minúscula; el punto no cierra tras una abreviatura de la lista, un símbolo de dos partes (`a. C.`, `EE. UU.`) o la inicial de un nombre; la raya pegada separa palabras | doc. 04 §1 |
| G10 | Sílabas según la RAE: la h intercalada no rompe el diptongo (`prohi-bir`) y dos débiles son diptongo aunque lleven tilde (`cuí-da-te`) | doc. 04 §1.1; doc. 08 §6.2 |
| G11 | `?`, `!` o `…` que no cierran frase pausan como una coma | doc. 04 §1 y §2.2 |
| G12 | Cambiar en el panel un ajuste que congela el snapshot (ORP, temporización, fuente, tema…) cierra la sesión y abre otra en el mismo punto y a la misma velocidad; cambiar el WPM solo abre segmento (G1) | doc. 07 §2.7; doc. 03 §2.3 |
| G13 | `session_block` guarda `startWordIndex` y `endWordIndex`: qué pasaje se leyó y dónde retomar (doc. 10 §103d) | doc. 03 §2.4 |
| G14 | Las cifras cuentan como palabras para el WPM, pero no entran en INFLESZ ni en Fernández-Huerta | doc. 04 §5.1 |
| G15 | Los atajos `+`, `-` y `?` se resuelven por el carácter que produce la tecla, no por su código (en el teclado español, «?» es Shift+MINUS) | doc. 07 §2.6 |
| G16 | La pausa para el reloj de verdad: `PresentationClock` ignora los fotogramas entre `pause()` y `resume()`. El panel y los diálogos paran el bucle | doc. 02 §2.3; doc. 07 §2.7 |
| G17 | Pasar a segundo plano cierra el bloque en curso con la sesión abierta, y otro sigue en el mismo ítem: la sesión se puede retomar aunque el sistema mate la app. Un bloque nunca se guarda dos veces | doc. 07 §7; doc. 02 §2.2; doc. 03 §2.4 |
| G18 | La sesión retomada usa **su** snapshot, arranca a la velocidad del último segmento guardado y se cierra si cambió la tasa de refresco (otra empieza en la misma palabra). `completed` solo si se vio todo el texto | doc. 07 §7; doc. 03 §2.3 |
| G19 | El WPM nominal de bloque y sesión es la media de los WPM pedidos ponderada por el tiempo nominal de cada segmento. Una palabra cuenta cuando se ve el ítem que la empieza. Un bloque que no empezó ninguna palabra guarda `-1` como pasaje. BACK, FORWARD y RESTART guardan la palabra de destino en `valueAfter` | doc. 03 §2.3 y §2.4; doc. 04 §7.4; doc. 07 §7.4 |
| G20 | El reparto A/B usa `SplitMix64Random`, cuya secuencia no depende de la versión de Kotlin; `rareWordRatio` y la proporción de sufijos abstractos se calculan sobre las palabras sin cifras; el ítem en curso tiene en cuenta el tramo que aún no se ha visto (dos retrocesos seguidos en pausa retroceden dos frases) | doc. 04 §3.1 y §5.2; doc. 03 §2.1. La regla del ítem en curso solo está aquí y en el código (`BlockRunner.currentItem`) |
| G21 | Marcador y panel enseñan el WPM que resulta junto al pedido cuando no coinciden (doc. 10 §32c, tope de G2); el resumen enseña el pedido | doc. 07 §2.1 y §2.7; doc. 04 §2.3 |
| G22 | `UserPreferences.coherent()` se aplica al guardar y al leer (`minWpm < maxWpm`, WPM inicial dentro, `minWordMillis < 60 000 / maxWpm`). `maxWpm`, `wpmStep` y `hapticsEnabled` van en el snapshot y pasan por G12; solo `minWpm` y las teclas de volumen se aplican en vivo | doc. 07 §9; doc. 03 §3 |
| G23 | Durante el 3 · 2 · 1 y el punto de fijación no se dibujan la palabra ni la marca de calibración; la cifra sale en el ancla, sobre la línea base de la palabra | doc. 07 §2.1; doc. 02 §2.3 |
| G24 | El bloque de calibración se lanza por `adb` con `--activity-clear-task`. Su registro lleva, por ítem, `actualOnsetNanos` y `onsetErrorNanos`, y en la cabecera las interacciones | doc. 08 §7; doc. 02 §2.3; `docs/timing-verification.md` |
| G25 | Cada ítem se dibuja en el fotograma que lo registra: el índice se escribe dentro de `withFrameNanos`, y al empezar no se dibuja nada hasta el primer fotograma del bucle. El registro de calibración cuenta también las pausas (`pauses`) | doc. 02 §2.3; doc. 08 §7 |

Ningún hueco de §7.5 seguía abierto, así que la fase 1 no cierra ninguno. **H6 se cerró al abrir la fase 2** (doc. 04 §1.1). H2 y H7, cerrados por decisión el 17-09-2026, quedan implementados: orientación vertical fija, y retomar con G17 y G18.

Fuera de los huecos G, la fase cerró **P7**, la lista de frecuencias para las palabras raras, que estuvo abierta desde el principio: FrequencyWords 2018 (CC BY-SA 4.0), recortada a las 5.000 formas más frecuentes, desde el 19-09-2026 (doc. 04 §5.2, doc. 03 §2.1). Los textos y las sesiones anteriores guardan `lexiconId = "NONE"`.

Quedan abiertos, sin decidir: el peso casi nulo de la subordinación en la dificultad (doc. 04 §5.2), el WPM inicial, que la especificación no fija (250, provisional; doc. 03 §3), y el borrado de textos con sesiones (doc. 03 §2.1). En el doc. 10 siguen sin responder §168, de la que solo está fijado que las sesiones de la fase 1 son `FREE`, y las dos personales, §169 y §170. Para la fase 5, los bloques con distinta configuración o distinto texto dentro de una sesión (doc. 03 §2.4, doc. 07 §7.1). Sin hacer: la poda de muestras de timing a los 6 meses (doc. 10 §29b, doc. 08 §8) y el panel al pausar de doc. 10 §107d (doc. 07 §2.7).

---

## 9. Huecos resueltos en la fase 2

> En cierre el 20-09-2026. Los huecos de esta fase salieron del mismo sitio que los de la fase 1: la especificación no decía nada de lo que el código necesitaba, o decía algo que no se sostenía al escribirlo. Siguen la numeración de §8, de G26 en adelante, y se resolvieron por propuesta (G26–G34), en las revisiones adversariales de cada oleada (G35–G42), en la auditoría del modelo de datos del 20-09-2026 (G43–G45) y en la revisión de honestidad del cierre (G46 y G47). Llevan su marca, «(fase 2)» o «(v3)», en los documentos donde quedaron escritos.

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G26 | **El modelo intermedio** es el documento con sus páginas y sus líneas, y cada línea lleva su papel —cuerpo, título, encabezado, número de página, nota, bibliografía— y cómo se une con la siguiente: espacio, salto de párrafo o nada. Los limpiadores no borran, marcan, así que la cadena es reversible y apagar uno recompone desde el documento extraído sin volver a extraer | doc. 05 §1.1 y §1.4 |
| G27 | **El contrato de un limpiador**: recibe el documento y devuelve otro con las líneas marcadas, el número de líneas afectadas (`affected`, que es la cifra que enseña la revisión) y, cuando la decisión no es segura, su confianza. Desde 0,7 se aplica sola; por debajo se propone y decide el usuario | doc. 05 §1.2, §3.4 y §4 |
| G28 | **El orden de la cadena no es el de los apartados**: las columnas y las notas se resuelven **antes** de unir líneas en párrafos —unir dos columnas en un párrafo es irreversible— y los títulos **antes** de la bibliografía, porque el título «Bibliografía» es lo que la delimita | doc. 05 §1.3 |
| G29 | **PdfBox va detrás de un puerto y en una sola pasada**: texto con sus coordenadas, su tamaño y su negrita, página a página, con los cortes de línea deducidos de los huecos y no del orden del fichero, y las páginas que PdfBox no puede procesar contadas y saltadas en lugar de tirar la importación. Y **sin BouncyCastle**: 10,6 MB que el APK se ahorra, porque los tres cifrados de contraseña que se encuentran en la práctica se descifran con la plataforma | doc. 05 §2.1; doc. 02 §1.3 |
| G30 | **El PDF escaneado se detecta y se dice, sin OCR**: tres páginas de muestra del documento entero, las del 25, el 50 y el 75 %, escaneado si todas tienen menos de 50 caracteres visibles, y el veredicto antes del selector de páginas | doc. 05 §2.1 y §5.1 |
| G31 | **La codificación de un TXT** se decide por una cadena de intentos que acaba en Windows-1252, que no falla nunca; los párrafos, por una de tres disposiciones —línea en blanco, sangría, corte a ancho fijo—, y al recomponer un texto cortado a ancho fijo **nunca se parte una frase**. El Markdown se lee recorriendo el árbol de commonmark-java, y lo que no es prosa se descarta | doc. 05 §2.3; doc. 02 §1.3 |
| G32 | **H6, la plausibilidad silábica**, y con ella la lista de frecuencias **entera**: `contains` mira las 50.000 formas para saber si una palabra existe, `isRare` sigue mirando el puesto 5.000, así que `lexiconId` no cambia y `rareWordRatio` sigue siendo comparable con lo medido en la fase 1 | doc. 04 §1.1 y §5.2; doc. 05 §3.4 |
| G33 | **Los títulos son la etiqueta del segmento**: dan nombre a los capítulos, salen del RSVP y no cuentan como palabras | doc. 05 §3.7 y §5.2; doc. 03 §2.1 |
| G34 | **Se lee por trozos.** Cada sesión es un trozo, con su `segmentId`, y los cortes se buscan por programación dinámica en fin de párrafo dentro del intervalo de palabras, con el fin de frase como salida cuando un párrafo no cabe. *Seguir* sale del avance del libro y no de la última sesión; *repetir* es el trozo de la última sesión completada | doc. 05 §5.2 y §5.3 |
| G35 | **Unir una palabra cortada exige tres letras por parte.** Con menos, el léxico y la plausibilidad deciden con demasiado poco y unen lo que no debían. La palabra siguiente se busca en el flujo del cuerpo, esté en la página que esté: el salto entre dos páginas que no son seguidas es un límite conocido, no una garantía | doc. 05 §3.4 |
| G36 | **La calidad de la extracción** se mide sobre el texto final y no sobre el modelo intermedio, con cinco síntomas, cada uno con su tolerancia, su saturación y su peso, y **umbral 0,8**. Es 🟦 una hipótesis de la app, calibrada con prosa generada y con la misma prosa rota a propósito, y hay que recalibrarla antes de usarla para excluir sesiones | doc. 05 §7; doc. 01 §2.11 |
| G37 | **Las palabras estropeadas son un síntoma aparte** de las que quedan fuera del léxico. Contadas juntas, una codificación mal leída no llegaba al umbral del primer síntoma y la extracción rota pasaba por buena, porque en español lleva tilde una palabra de cada diez | doc. 05 §7 |
| G38 | **La vista previa de la revisión se acota** a 160 palabras u 8 bloques, títulos incluidos: el índice de un libro son cien renglones cortos que se marcan como títulos y sin tope la vista previa era el índice entero. Y el aviso de que el texto se quedó sin palabras depende del **recuento** y no de que la vista previa traiga párrafos: con palabras no se dice que no las haya (P1) | doc. 05 §4 |
| G39 | **La revisión se evalúa de una en una en toda la app**, y las miniaturas se dibujan en un solo hilo. Evaluar es CPU pura, así que cancelar descarta el resultado pero no para el cálculo: apagar cuatro limpiadores seguidos dejaría cuatro cadenas corriendo para quedarse con una, con el pico de memoria multiplicado por cuatro | doc. 05 §4 y §5.1 |
| G40 | **Sin «velocidad sugerida» en la revisión** hasta la fase 5. Estaba en el esbozo de la pantalla; sin comprensión medida sería un número inventado (doc. 00 P1) | doc. 05 §4 |
| G41 | **El trozo elegido al abrir el lector queda fijado** mientras dure la pantalla, también cuando lo elegido fue el texto entero. Es lo que sostiene la garantía de G12: volver a elegirlo trocearía un texto de la fase 1 y la palabra guardada para retomar no existiría en el trozo nuevo | doc. 05 §5.3; doc. 07 §2.1 |
| G42 | **La posición del trozo se dice solo en la primera cuenta atrás** de cada lectura, la del principio y la de una sesión que se retoma; las de después del panel o de volver de segundo plano caen dentro del bloque, donde no hay nada más que el texto | doc. 07 §2.1 |
| G43 | **El borrado de textos**, que doc. 03 dejaba sin decidir: borrado lógico con `removedAt` si el texto tiene sesiones, borrado de fila y ficheros si no tiene ninguna, nunca en los curados, y las consultas se protegen solas en lugar de fiarse de quien llama | doc. 03 §2.1 |
| G44 | **La procedencia de la importación** (esquema v3): once columnas en `text` con qué limpiadores se apagaron, cuántas uniones se aplicaron, se confirmaron y se rechazaron, si pasó por el editor, con qué versión de la cadena, qué páginas se eligieron, con qué fórmulas se midieron la calidad y la dificultad y qué género propuso la heurística. Cada número con el identificador de su fórmula, y cada columna con su centinela para las filas de la v2, porque el fichero original no se copia y nada de esto se recupera después | doc. 03 §1, §2.1 y §4 |
| G45 | **Un carácter es una letra o una cifra**, la misma unidad en el texto, en el segmento (`charCount`, v3) y en lo que presentó una sesión; antes la sesión sumaba también los signos de dentro de la palabra y dividir una cifra por la otra no significaba nada. Y la **bibliografía apartada se guarda** en su fichero, junto a las notas: era lo único que la ingesta tiraba sin dejar rastro | doc. 04 §7.3; doc. 03 §2.1, §2.3 y §5.1 |
| G46 | **El tamaño del trozo no va al `SessionConfigSnapshot`** y su ajuste no lleva el aviso de comparabilidad: no cambia la presentación, y cada segmento guarda ya sus palabras, que es lo que el análisis compara. A cambio, la pantalla dice a qué textos se aplica, porque un texto con trozos leídos conserva los que tiene | doc. 03 §3; doc. 07 §9 |
| G47 | **Los tests de las cadenas entran en los plurales**, con la clave `nombre#quantity`, y leen los `strings.xml` de todos los módulos como entradas de su tarea. La fase 2 estrenó dieciséis plurales, y hasta entonces una frase prohibida dentro de un `<item>` pasaba el CI. En el mismo repaso, dos cadenas dejaron de prometer: repetir un trozo ya no «sirve para ver qué recuerdas» —sin preguntas no hay retención medida— y unos trozos parecidos «hacen más comparable» una sesión con otra, en lugar de ser «lo que permite» compararlas | doc. 07 §10; doc. 05 §6; doc. 00 §4 |

**Tres hallazgos de las revisiones se rebatieron**, y conviene que quede dicho por qué:

1. El mensaje del PDF escaneado **no cita el EPUB**, aunque el encargo lo pedía con esas palabras: la fase 2 no lee EPUB y el selector no lo ofrece, así que mandar al usuario a un EPUB lo llevaría derecho al mensaje de formato no admitido. Cuando el EPUB entre, la cadena vuelve a nombrarlo (doc. 05 §2.1).
2. Los tramos del filtro de dificultad de la biblioteca cortan en **0,35 y 0,6**, y no en los 0,33 y 0,66 que pedía la tarea, porque esos son los cortes de las etiquetas que la app ya escribe: filtrar «fácil» y ver «Media» al lado sería un error de la app, no del usuario (doc. 05 §6).
3. Las propiedades de `:domain` **sí tienen semilla fija**: la pone el *convention plugin* de los módulos JVM para todos ellos, `:domain` incluido, y una configuración de propiedad sin semilla explícita la hereda. No hacía falta fijarla a mano.

De los huecos H de §7.5 no quedaba ninguno abierto al empezar la fase; **H6** se cerró al abrirla (doc. 04 §1.1). De lo que §8 dejaba sin decidir, esta fase cierra el **borrado de textos con sesiones** (G43); siguen abiertos el peso casi nulo de la subordinación en la dificultad (doc. 04 §5.2), el WPM inicial, que la especificación no fija (doc. 03 §3), y las dos preguntas personales de doc. 10 §169 y §170.

Abiertos **nuevos**, los tres que deja la fase: el editor de la revisión con un libro entero (doc. 05 §4), con qué fórmula se midió la dificultad que cada sesión congela (doc. 03 §2.3) y la recalibración de la métrica de calidad y de la heurística de género con textos reales (doc. 05 §6 y §7). Los tres están en doc. 08 §8, por orden de urgencia.

---

## 10. Huecos resueltos en la fase 3

> Escrito el 20-09-2026, con la fase todavía **abierta**: falta A5, la revisión humana de los 168 ítems, que es lo único que convierte el corpus en calidad A y lo único que no puede hacer nadie más. Lo de aquí es lo que decidió el código mientras tanto. Siguen la numeración de §9, de G48 en adelante.

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G48 | **`:qgen:api` es el único módulo de qgen que `:domain` puede nombrar**, y la guarda del *convention plugin* lo dice por su ruta exacta. El prefijo `:qgen` se escribió en la fase 0, antes de que existiera ningún módulo de qgen, y lo que quiere impedir es que la lógica conozca a los **generadores**, no que ignore el contrato que doc. 02 §3 pone justo ahí. La excepción alcanza a `:domain`, a los hermanos de qgen y a `:tools:`, y está probada en negativo en los dos sentidos | doc. 02 §6; `lectio.jvm.engine` |
| G49 | **La calidad A la dan una firma y una huella.** `reviewedBy` sin `textSha256` no basta —sería un campo que se copia y se pega— y un cuerpo que ha cambiado desde la firma devuelve el conjunto a B, porque los offsets se desplazaron y la revisión «con el texto delante» ya no se refiere a este texto. De ahí sale que los doce borradores puedan viajar en el APK desde ya: entran como **B**, sirven para entrenar y la regla de oro los deja fuera de una línea base, que es exactamente lo que son | doc. 06 §2.2 y §2.4 |
| G50 | **Un ítem con `answerableWithoutText` a cierto rechaza el fichero entero.** Es el resultado del filtro 1, el único de los tres que no se automatiza; cuando una persona marca que el ítem se respondió con el texto tapado, la máquina obedece sin discutir. Cargarlo sería medir conocimiento previo y llamarlo comprensión lectora | doc. 06 §2.2 y §2.3 |
| G51 | **Suelo de cuatro ítems que puntúen** por debajo del cual el generador local declara «sin medir». No está en los documentos y se decide aquí: con cuatro ítems y cuatro opciones la escala bruta va de 25 en 25 puntos y la corregida ya distingue mal un 50 % de un 75 %; con tres, la medida es el ruido | doc. 06 §3.3 |
| G52 | **Un señuelo numérico no puede ser otra cifra del propio texto.** Perturbar un dígito conserva el orden de magnitud, pero en un listado de «elemento 37» los tres señuelos de 37 son 31, 34 y 39, que también estaban, y el ítem tendría cuatro respuestas buenas. Lo encontró el test del listado, no la lectura del código | doc. 06 §3.1 |
| G53 | **En la idea principal, la longitud ordena los distractores pero no los filtra.** Con filtro estricto, un trozo de frases desiguales se quedaba sin idea principal siempre. Se acercan lo que se puede y decide `QuestionQualityGate`; si aun así la correcta destaca, el ítem se cae y el conjunto declara que falta el tipo, que es mejor que una pregunta que se responde eligiendo la frase más larga | doc. 06 §3.1 y §3.3 |
| G54 | **`text.reservedFor` (esquema v5)** y la prohibición de gastar entrenando las preguntas de un texto reservado. Es lo único de la fase que no se puede deshacer: la línea base son dos rondas separadas por una semana sobre cuatro textos que el lector no haya visto, y entrenar con uno de ellos un martes deja sin medida el martes siguiente. El centinela es `"UNKNOWN"` y no `"NONE"` aunque se pudiera deducir: escribir lo deducido haría imposible distinguirlo de lo medido | doc. 03 §4; doc. 06 §2.2 |
| G55 | **La semilla de las preguntas sale del hash del segmento**, no de la sesión ni de un sorteo. El mismo trozo da siempre las mismas preguntas, que es lo que permite comparar dos lecturas del mismo texto, y no hay nada nuevo que guardar en el `SessionConfigSnapshot` ni que migrar | doc. 03 §2.5; `CLAUDE.md` |
| G56 | **La fórmula de la velocidad efectiva no lleva el aviso de los ajustes congelados**, y las otras dos palancas de comprensión sí. Cada sesión guarda en `scoreFormulaId` con cuál se midió, así que cambiarla **recalcula** el histórico en vez de invalidarlo; cambiar cuántas preguntas van por bloque no se puede recalcular. Con el aviso puesto, la pantalla se contradecía con su propia nota | doc. 04 §7.2; doc. 07 §9 |
| G57 | **Las medias de las estadísticas dejan fuera las sesiones excluidas del análisis**, no solo las no medidas. `excludedFromAnalysis` significa «esta no entra en las series que se analizan»; si entrara en la media, el campo no significaría eso. Lo enseñó la captura, no la lectura del código | doc. 03 §2.3; doc. 08 §8 |
| G58 | **La medida de línea de 60–70 caracteres del modo 1 no se cumple en un móvil**, y se dice en el código en vez de dejar el comentario falso: en 411 dp a 18 sp salen unos 45, y llegar a 65 pediría bajar a 12 sp, que se lee peor que una columna corta. El tope de ancho queda para tablets. Al medirse siempre en el mismo teléfono (N=1) la columna es la misma en todas las sesiones y no contamina la comparación | doc. 07 §2.4 |
| G59 | **La puerta de calidad vive en dos sitios con los mismos números**, y hay un test que los compara. `:tools:corpus-authoring` revisa los ficheros escritos a mano y `QuestionQualityGate` los ítems generados; el primero es una herramienta de consola que el código de producción no puede enlazar, así que el test es la única forma de que no se separen | doc. 06 §3.3 |
| G60 | **La sesión congela también el identificador de la fórmula de dificultad** (`session.difficultyFormulaId`), que la fase 2 dejó abierto. Se copia del texto al empezar y no se vuelve a mirar: `text.difficultyFormulaId` describe la última medida del texto, no esta copia | doc. 03 §2.3 y §6 |
| G61 | **La trampa se reconoce por su forma, y queda dicho.** Quien aprenda que en cada bloque hay un ítem cuya respuesta es «nada de esto» lo acertará sin leer, y a partir de ahí la trampa deja de medir. Se mitiga sorteando su posición, no se resuelve, y el aviso dice que la trampa **se falló** —que sigue siendo informativo— y no que se acertó | doc. 06 §3.1 |

**Lo que la fase 3 deja abierto**, por orden de urgencia:

1. **A5, la revisión de los 168 ítems.** Es tuya y no la puede hacer nadie más: el filtro 1 mide una propiedad de **este** lector (doc. 06 §2.3). Empieza por los cuatro textos de la línea base —`div-004`, `nar-004`, `div-002` y `nar-005`—, que no admiten una segunda oportunidad.
2. **La línea base no puede completarse hasta A5.** El código está: modo 1, `Purpose.BASELINE`, textos reservados y su protección. Pero `findUnused` solo admite calidad A, y todo lo que viaja en el APK es B, así que hoy una sesión de línea base diría «sin medir» con su motivo. **Por eso el entrenamiento no está bloqueado** (doc. 10 §83b pide que lo esté): bloquearlo hoy dejaría la app inservible hasta que el corpus esté firmado. Se cierra al promover los ficheros a `docs/corpus/aceptados`, **y no solo**: la revisión de cierre de la fase 5 encontró que ninguna navegación abre todavía una sesión de línea base (el modo 1 con `origin = BASELINE` y el cuestionario con `purpose = BASELINE`) y que ningún caso de uso escribe la línea base en el perfil (`baselineWpm`, `baselineComprehension`, `baselineMeasuredAt`) al cerrarla medida. Sin eso, tras A5 el perfil seguiría en «sin hacer» y el prior con línea base de doc. 04 §6.2 no correría. Va con la orquestación del punto 3.
3. **La orquestación de las dos rondas** (doc. 10 §85b): qué texto toca, cuándo se propone la segunda a los siete días y cómo se marca contaminada si se entrenó entre medias. Nada de eso se puede probar sin corpus de calidad A.
4. **Los umbrales del validador siguen medidos sobre dos textos** (doc. 01 🟦). Al llegar al cuarto revisado hay que volver a imprimir las tablas antes de darlos por fijados.
5. **Los dos ejercicios de la línea base de doc. 10 §84d** —campo visual y procesamiento— esperan a la fase 6, que es cuando existen.

## 11. Huecos resueltos en la fase 4

> Escrito el 21-09-2026, al cerrar la fase. La fase 4 **no está en el camino corto** de la v1 (doc. 10 §166d) y se hizo porque la pidió el usuario. Las cuatro decisiones que bloqueaban se respondieron al abrirla (§47c, §48b+d con §49b, §50b+d y §54d, doc. 10); lo de aquí es lo que decidió el código sobre la marcha. Siguen la numeración de §10, de G62 en adelante.

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G62 | **Un grupo puede cruzar un final de frase, con una penalización de 4,0, y nunca uno de párrafo** (§50b+d). El párrafo es una frontera dura del `Chunker`, no un coste: un salto de párrafo es siempre un ítem suelto. El 4,0 está entre la palabra funcional (3,0) y la huérfana (6,0), y es 🟦 una conjetura de esta fase: doc. 04 §4.2 no preveía el término | doc. 04 §4.2 |
| G63 | **El modo 4 y el modo 2 duran lo mismo al mismo WPM nominal porque apuntan al mismo objetivo**, `palabras × 60 000 / WPM`, que no depende de cuántos ítems haya; no porque se afine una fórmula. La igualdad tiene una precondición y el código no finge lo contrario: a 900 WPM con grupos de dos, el coste fijo de 80 ms puede no caber, y entonces `fit.exact` es falso y el bloque sale **más lento, nunca más rápido** (doc. 10 §32c). Lo encontró una revisión adversarial, no la lectura del código | doc. 04 §4.3; doc. 08 §3 (D) |
| G64 | **La `b` de `a + b·c` no se vuelve negativa para cuadrar**: recortarle tiempo al contenido sería inventarse velocidad. Y el techo de un grupo es `maxFactor × base × palabras del grupo`, no el de una palabra, o un grupo de seis duraría menos que lo que contiene | doc. 04 §4.3 |
| G65 | **La `c` de `a + b·c` son letras y cifras**, con la misma definición que `TextMetrics.charCount`, para una palabra suelta, un trozo o un grupo. Antes un grupo contaba sus letras y una palabra su longitud con signos, y la `b` se resolvía sobre la mezcla | doc. 04 §4.3 y §7.3 |
| G66 | **En `FIXED_PLUS_LINEAR` las pausas conservan su duración** y no entran en el reparto; en `PROPORTIONAL` se escalan como en el modo 2 | doc. 04 §4.3 |
| G67 | **Los grupos viven en `RsvpItems` y `RsvpPlan`**, la misma línea temporal que consume todo el lector, y no en una propia de `:engine:chunking`, que se queda con la partición. Así `BlockRunner`, el registro del timing, los tramos y el retomar no tienen dos caminos, y el experimento D compara dos disposiciones y no dos implementaciones. La disposición sin grupos es idéntica bit a bit, con un test que lo fija | doc. 04 §4 |
| G68 | **Tres definiciones cambian con los grupos, y las tres por lo mismo.** `wordsIn` cuenta las palabras que **empiezan** en cada ítem, n en un grupo, o quinientas palabras de cinco en cinco declararían cien y con ellas el WPM que la regla 2 pone al lado de la comprensión. `firstItemOf` y `firstItemOfWord` devuelven el ítem que **contiene** el token o la palabra: la búsqueda anterior devolvía -1 para el interior de un grupo y retroceder saltaba al principio del bloque. Y `wordIndex` de un ítem sin palabras es el del ítem anterior: la pausa tras un grupo apunta al grupo | doc. 04 §4.3 |
| G69 | **`presentation_sample.itemWords` son las palabras que empiezan en el ítem** (n en un grupo o en una zona) **e `itemChars` sus letras y cifras**. `orpIndex` de un grupo es la letra dentro del grupo sin sus signos de apertura; con la estrategia A/B manda la frase de su primer token. En los modos 2 y 3, `itemChars` sigue siendo el núcleo con sus signos internos: unificarlo mezclaría unidades dentro del modo 2 | doc. 03 §2.4 |
| G70 | **«3 palabras/fijación» es un tope, no una cuenta**: el máximo de palabras de un grupo es el pedido, y el objetivo en píxeles es ese número por el ancho medio de una palabra **de ese texto con esa letra** (§47c) | doc. 04 §4.2; doc. 07 §2.2 |
| G71 | **El ancho máximo de un grupo lo pone el lado más corto de su ancla real.** Las estrategias de ORP ponen tope al índice —cinco letras en la proporcional—, así que suponer el ancla al 35 % no basta: cada grupo elegido se mide una vez con su ancla y el que no cabe se vuelve a partir. Un test con un `TextMeasurer` real comprueba que ninguno se sale | doc. 04 §4.2; doc. 07 §2.2 |
| G72 | **La sesión del modo 4 es `CHUNKED` lleve ORP o no**: guardada como RSVP, la fase 8 no podría separar las dos condiciones del experimento D. Y el bloque de calibración (doc. 08 §7) fuerza una palabra por ítem, o el informe de timing dejaría de medir lo mismo en cualquier móvil | doc. 03 §2.2; doc. 08 §7 |
| G73 | **El punto del modo 4 sale con guía 2 o más**, como dice doc. 07 §2.2; la tabla de doc. 04 §4.4 es del modo 5 y con guía 1 pone un punto. Es una incoherencia de los documentos que se deja escrita y no se resuelve: en el modo 4, con guía 1 no hay punto | doc. 07 §2.2; doc. 04 §4.4 |
| G74 | **Los niveles de guía del modo 5, con un arreglo a la tabla**: el nivel 2 es «zona resaltada, resto legible» y no lleva punto; el punto va en el 3, marcado, y en el 1, tenue. En una pausa de frase la zona anterior sigue marcada, porque apagarla en cada final de frase haría parpadear la página; y al reanudar tras un toque, la pausa de 1 s enseña la página y no el punto del RSVP, que en una página no señala nada | doc. 04 §4.4; doc. 07 §2.3 |
| G75 | **Una zona del modo 5 es un grupo del modo 4**: la misma línea temporal, el mismo reparto del tiempo, el mismo registro y los mismos tramos. La duración de una zona sale de donde sale la de un grupo, y no hay un segundo camino que pueda discrepar | doc. 04 §4.4; doc. 07 §2.3 |
| G76 | **Cada renglón se parte con el ancho de la columna**, no con el de su texto (`targetPx = anchoColumna / k`), o el último renglón corto de un párrafo saldría en tres zonas de una palabra. **Con k = 1 la zona es el renglón entero** por construcción; con k ≥ 2 el número de zonas puede no ser exactamente k, porque el coste es un objetivo de ancho y no una cuenta | doc. 04 §4.4 |
| G77 | **La maquetación sí parte palabras**, tras el guion de un compuesto o una más ancha que la columna, aunque no ponga guiones de corte. El token es del renglón donde empieza y su zona se corta en el borde de ese renglón; antes acababa en la letra del renglón siguiente. Lo mismo al revés: una raya que la maquetación deja al final del renglón anterior no cuenta para la zona del siguiente, que empezaba casi en el borde derecho y, con el ORP activado, hacía fallar la compilación (revisión de E) | doc. 04 §4.4 |
| G78 | **El ancla de cada zona la pone el mismo resolutor que la del modo 4**, así que la estrategia A/B también vale aquí. Las estrategias cuentan sobre el texto de la zona con sus signos, así que pueden señalar uno: un signo de cierre o el espacio llevan el punto a la última letra de la palabra anterior, y uno de apertura —«¿», «(», la raya— a la primera de la siguiente, que es la suya | doc. 04 §4.4 |
| G79 | **La página del modo 5 es la del modo 1** (`PageCompiler`, 18 sp, interlineado 1,55): con una fijación por renglón y guía 0 el modo 5 es lectura convencional con marcapasos, y eso solo es cierto si la página es la misma. La sesión congela esa letra y no la del RSVP (`asPaged`): sin ello guardaría 34 sp de una página pintada a 18. Por lo mismo, el panel y los atajos no ofrecen tamaño de letra ni guía central sobre una página: cambiarlos cerraría la sesión sin cambiar nada de lo que se ve | doc. 03 §2.3; doc. 07 §2.3 y §2.7 |
| G80 | **Al retomar manda la sesión, que guardó su modo, y lo que decide se queda** para las cargas siguientes —reconfigurar, repetir el trozo—. El trozo siguiente se lee en el modo de la lectura en curso, no en el de la ruta por la que se entró | doc. 07 §2.3 |
| G81 | **Cada modo, su palanca en el teclado**: en el modo 5, `1`–`9` piden fijaciones por renglón; en el modo 4, palabras por fijación. `G` cicla el nivel de guía **hacia abajo**, que es la dirección del entrenamiento. Pedir más del tope da el tope y no reabre la sesión | doc. 07 §2.6 |
| G82 | **`chunkTimingId` y `chunkingStrategyId` no admiten el centinela `"NONE"`** de antes de la fase 4, y `coherent()` corrige cualquier identificador que no conozca. Lo destapó una captura: la fila de Ajustes enseñaba «Proporcional» mientras la sesión congelaba «NONE». El coste fijo de aparición **no se expone en Ajustes** aunque el ajuste exista: §49d dice que se estime de los datos a partir de la fase 7 | doc. 03 §3; doc. 07 §9 |
| G83 | **El modo 1 se lee en páginas, y es la misma página que la del modo 5** (doc. 10 §57b): se pasan deslizando, sin animación. La sesión congela lo que el modo **aplica** y no lo que digan los ajustes: una fijación por renglón, una palabra por fijación, guía 0 —o el renglón resaltado, con marcapasos— y el marcapasos con su velocidad. Congelar el nivel de guía del usuario diría «guía 3» de una lectura que no la tuvo. El ORP se congela como está: sobre una página solo dice dónde iría un punto, y el nivel de guía ya dice que no se dibujó ninguno | doc. 07 §2.4; doc. 03 §2.3 |
| G84 | **El modo 1 guarda un bloque `REAL_TEXT` por lectura**, para que las marcas tengan de qué colgar, y **lo que no se midió no se hace pasar por medido**: sin marcapasos, `nominalWpm = 0` en el bloque y en la sesión, ningún evento de timing y `timingValid = true`, porque no hubo presentación que pudiera ir mal; el recuento a cero lo distingue de un timing medido. Con marcapasos, la sesión hereda su velocidad y su timing: un marcapasos a saltos la deja fuera del análisis. Antes la sesión guardaba el tope de 900 WPM como velocidad pedida y su timing de creación (revisión de E). El bloque lleva siempre su segmento 0, que es el que nombran las marcas, y con marcapasos sus muestras de timing, las mismas que el lector (auditoría de datos) | doc. 03 §2.4 |
| G85 | **Una marca de relectura es un `REREAD_MARK`** con la primera palabra de la página a la vista, que es todo lo que se sabe sin eye tracking (doc. 10 §58c), y **no suma a los retrocesos**: `backtrackCount` significaría dos cosas según el modo | doc. 03 §2.4 |
| G86 | **El marcapasos es otro modo, `CONVENTIONAL_PACED`** (doc. 10 §54d), y es el resalte del modo 5 con una fijación por renglón (§55b), al WPM de partida de los ajustes hasta que el adaptativo de la fase 5 fije un objetivo. **No pasa la página**: si quien lee va por otra, no se ve. Lo que mide el modo sigue siendo el tiempo de quien lee, así que el WPM del bloque es el suyo y no el del marcapasos. La línea base no lo admite | doc. 07 §2.4 |
| G87 | **El cronómetro del modo 1 descuenta el segundo plano** (doc. 10 §104b), con `nanoTime`, y el marcapasos se para donde estaba. Sin esto, una llamada de cinco minutos a mitad de un trozo de dos guardaba 71 WPM como lectura de control válida, y al volver el resalte saltaba los renglones que no había marcado. Al volver no hay 3 · 2 · 1: el texto no se mueve. Va en `ReadingStopwatch`, con sus tests, porque el ViewModel no tiene arnés | doc. 07 §2.4 |
| G88 | **«He terminado» sale al llegar a la última página, atrás pregunta, y una sesión del modo 1 no se retoma nunca.** Terminar en la primera de tres guardaba el trozo entero en el tiempo de una página, por completo. Salir sin terminar la cierra como incompleta; la que quedó abierta al morir la app la cierra `SessionLifecycle.resumable`, y el lector se niega a retomarla. Ofrecerla la abría en el RSVP, que guardaba bloques RSVP bajo el modo de control. Lo encontraron tres de las cuatro lentes de la revisión de E por separado | doc. 07 §2.4; doc. 03 §2.4 |
| G89 | **La pista de los gestos del modo 1 está en la ficha, no en la pantalla de lectura**, y el hueco de abajo de la página crece con la escala de letra del sistema: al 150 % la pista tapaba el último renglón, y solo se quitaba marcando una relectura falsa. Con TalkBack, la página se lee como texto y tiene sus acciones: pasar página y marcar | doc. 07 §2.4 y §10 |
| G90 | **Las medias de las estadísticas van por modo**, y cada sesión dice en qué modo se leyó. Desde la fase 4 hay seis condiciones de lectura, y una media de todas subiría o bajaría con cuántas sesiones hubo de cada una, no con cómo se lee. El marcapasos se promedia aparte (§54d) | `summaryOf`, en `:feature:stats` |
| G91 | **§107d se lee como «a + c»**: la pulsación larga sigue abriendo el panel, y la pausa enseña además un botón «Abrir el panel». No se abre solo en cada pausa: el panel se cierra con 3 · 2 · 1, y §38c deja a propósito un punto de 1 s tras un toque, así que cada pausa costaría tres segundos | doc. 07 §2.7; doc. 10 §107 |
| G92 | **`←` se decide al soltarla o al hacerse larga** (doc. 10 §39d): corta, una frase; larga, en cuanto lo es y una sola vez, un párrafo. Larga es el tiempo de pulsación larga del sistema o la marca `FLAG_LONG_PRESS`. Va en `BackKeyPress`, con sus tests | doc. 07 §2.6 |
| G93 | **El reparto del tiempo de un bloque agrupado (`ChunkFit`: la `b`, la escala y `exact`) no se guarda, porque se recalcula**: es determinista a partir del texto, del snapshot —con `chunkTimingId`, que versiona la fórmula—, del WPM y el ítem inicial de cada segmento y de los saltos de `interaction_event`. La fase 8 lo recalcula con `RsvpPlan.build` para filtrar por `exact` (G63). Lo que no puede pasar es cambiar la fórmula sin cambiar de identificador. El código decía que se guardaba; lo encontró la auditoría de datos | doc. 04 §4.3 |
| G94 | **La letra del lector no sigue la escala del sistema**, como ya decía doc. 07 §10 y ningún lector hacía (`ReaderDensity`). Con la letra del sistema al 150 %, una sesión que congelaba 18 sp se pintaba a 27, y en los modos 1 y 5 cambiaban además los renglones, las páginas y las zonas sin que nada lo registrara. Venía de la fase 1; la fase 4 lo agravaba, porque en una página la escala cambia la maquetación entera. Lo encontró la auditoría de datos | doc. 07 §10; doc. 03 §2.3 |
| G95 | **Las filas de antes de estos arreglos no se migran.** Solo existen en compilaciones de desarrollo: el modo 1 de la fase 3 guardaba 900 WPM pedidos y ningún bloque, y el modo 5 de antes de la revisión de D congelaba 34 sp y la guía de los ajustes. Si alguna llegara a un móvil de verdad, las del modo 1 se reconocen por no tener bloque; las del modo 5, no | doc. 03 §2.4 |

**Lo que la fase 4 deja abierto**, por orden de urgencia:

1. **Probar los modos 4, 5 y 1 en tu móvil.** Esta fase no se ha comprobado en el emulador ni en un dispositivo: todo lo que dice este apartado sale de tests JVM, de capturas de Robolectric y de dos revisiones adversariales. Lo que más puede cambiar al verlo de verdad es el timing de una zona sobre una página que no se mueve, el aspecto de los niveles de guía y si el marcapasos del modo 1 se sigue o se ignora con naturalidad.
2. **Los dos ViewModels del lector no tienen arnés de tests.** Lo que vive en ellos —que una sesión del modo 5 retomada siga en el modo 5, que Ajustes no reabra una sesión sobre una página, el ciclo de vida del modo 1— lo han comprobado las revisiones y la lectura del código, no un test. Lo que se pudo sacar a una pieza pura sí lo tiene: el cronómetro, la flecha, la geometría de las zonas y el dominio.
3. **Los números de la fase son conjeturas 🟦**: el coste fijo de 80 ms (se estima de los datos en la fase 7, §49d), la penalización de 4,0 por cruzar una frase y el ancho medio de palabra como unidad del objetivo. Ninguno se ha contrastado con una lectura real.
4. **La igualdad del experimento D tiene una precondición** (G63): a mucha velocidad con grupos cortos, `fit.exact` es falso. El análisis de la fase 8 tiene que recalcularlo (G93) y filtrar por él, o decir que no lo filtra. Y doc. 01 §2.1 define D contra la lectura convencional mientras doc. 08 §3 lo define contra el modo 2: hay que decidir cuál antes de preregistrarlo.
5. **La incoherencia entre doc. 07 §2.2 y doc. 04 §4.4 sobre el punto con guía 1** (G73) sigue escrita y sin resolver: es de los documentos, no del código.
6. **El aviso de TalkBack de doc. 07 §10** sigue sin hacer; la página del modo 1 ya es legible con TalkBack (G89), el lector RSVP no lo pretende.
7. **Lo que la auditoría de datos dejó para su fase:**
   - la curva de doc. 03 §6 en el modo 1, cuyo eje no puede ser `nominalWpm` (fase 5);
   - `answer.blockId`, que sigue siempre nulo porque el cuestionario se abre con la sesión y no con el bloque: hoy se recupera cruzando por sesión, y deja de poder hacerse cuando una sesión tenga bloques con configuración distinta (fase 5, doc. 09 §7.2);
   - que las pruebas de transferencia se lean sin marcapasos, como la línea base (fase 8);
   - el desfase de doc. 03 que viene de la fase 3: el proto de §3 sin los campos 65 y 66, los valores por defecto de `score_formula_id` y `confidence_rating_enabled`, el snapshot sin `questionsPerBlock` ni `optionCount`, la sesión sin `difficultyFormulaId` y las migraciones, que se quedan en la v3. Viene de la fase 3, ya fusionada en `main`: se pone al día cuando se toque doc. 03.

## 12. Huecos resueltos en la fase 5

> Escrito el 21-09-2026 y cerrado el 23-09-2026. Las dos cosas que quedaban se decidieron al cerrar la fase: **el adaptativo entra** aunque sus criterios de aceptación se cumplan en tres pares de nueve (doc. 10 §159, doc. 04 §6.5), y **la sesión de varios bloques** de doc. 07 §7.1 pasa a la fase 6. Al abrirla se preguntaron §89 y §137, por compuestas, y dos que el cuestionario no tiene (qué es una sesión del programa en esta fase, y que el nivel 7 conserva su prueba de transferencia); el resto se aplicó con su recomendación (doc. 10, cabecera). Lo de aquí es lo que decidió el código. Siguen la numeración de §11, de G96 en adelante.

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G96 | **Los 16 buckets de §92b son familias**: de modo —palabra a palabra, grupos, página con ritmo (el modo 5 y el 1 con marcapasos), página sin ritmo— y de género —narrativa, informativo, argumentativo, especializado—; los modos sin lectura con ritmo propio no tienen bucket. Un test rompe al añadir un valor sin mapear. Los buckets son del controlador: el análisis sigue separando por modo | doc. 10 §92; doc. 03 §2.7 |
| G97 | **La observación es el bloque con preguntas**: su WPM en el eje de su familia —el nominal con ritmo impuesto, el real en la página sin ritmo, cuyo nominal es 0—, su comprensión corregida y su peso, que son las respuestas que puntúan (sin la trampa y solo las inmediatas: una prueba de retención no infla el peso). Filtro: `excludedFromAnalysis` | doc. 03 §6; doc. 04 §6.2 |
| G98 | **Qué sesiones alimentan el adaptativo**: las del programa y las libres, medidas y dentro del análisis; la línea base solo da el prior; experimentos y transferencia, nada. Para los niveles, solo las del programa, y un sondeo tampoco | doc. 07 §6; doc. 04 §6 |
| G99 | **`adaptive_update`, una fila por sesión y bucket**, con índice único: hace reconstruible cada ajuste y guarda la serie de la velocidad sostenible, que no se recalcula con la fórmula de hoy | doc. 03 §2.7 y §6 |
| G100 | **Los umbrales de §6.3 y de los niveles se comparan en bruta**, y `lastComprehension` guarda la bruta: la versión anterior de doc. 03 decía «corregida» y era un error del documento. Solo la curva trabaja en corregida | doc. 04 §6.3; doc. 03 §2.7 |
| G101 | **El desbloqueo se acumula dentro del nivel; bajar pide tres seguidas por debajo del 70 %**, y solo se propone. Tras bajar, el nivel no vuelve a subir solo: se sube a mano, a niveles ya desbloqueados. `currentLevel` sube únicamente con la sesión que abre el siguiente por primera vez | doc. 07 §6; doc. 10 §91 |
| G102 | **Con línea base, el prior pone w50 = WPM basal + 2·s** 🟦 y el objetivo de partida en el basal. El prior de cada bucket se guarda con su estado (tres columnas): sin él una actualización no es reproducible | doc. 04 §6.2; doc. 01 §2.12 |
| G103 | **El sondeo es un papel de la sesión** (`session.role`, `STANDARD` o `PROBE`, centinela `"UNKNOWN"` en las filas anteriores, como `reservedFor`) y se decide por contador (`sessionsSinceProbe`), no por fecha | doc. 03 §2.3 y §2.7; doc. 10 §89 |
| G104 | **Escalas del prior (0,1; 250; 100), suelo de ruido 0,15 y `fitConfidence = n/(n + 8)`** 🟦, calibrados con lectores simulados | doc. 04 §6.2; doc. 01 §2.12 |
| G105 | **Las rachas se actualizan antes de las reglas, y una subida consume la racha**: sin eso, seis sesiones altas seguidas subían seis veces | doc. 04 §6.3 |
| G106 | **El objetivo no se redondea al paso de velocidad**, y **el tope del 15 % se calcula en decimal exacto**: con el paso, las reglas quedaban inertes por debajo de unos 225 WPM; en coma flotante, 400 × 1,15 daba 459 | doc. 04 §6.3 y §6.5 |
| G107 | **El orden del controlador**: sin medida, solo la fatiga; reajuste y rachas; propuesta (reglas, curva o resultado del sondeo); tope del ±15 %; tope de fatiga; límites del lector, que mandan. `minWpm` sale de los ajustes de hoy, porque el snapshot no lo congela | doc. 04 §6.3 |
| G108 | **Objetivo inalcanzable** (`TARGET_UNREACHABLE`): si la asíntota queda por debajo del objetivo corregido, mandan las reglas con la bruta, la sostenible no se enseña y una serie de ceros no es meseta | doc. 04 §6.2 |
| G109 | **El objetivo se convierte con la *k* que congeló la sesión**, no con la de la configuración del motor | doc. 04 §6.2 |
| G110 | **La meseta**, con 15 observaciones en la ventana como mínimo, sobre ocho sostenibles de ajustes con observación y curva activa, y con una tolerancia de pendiente del 3 % 🟦 además de la *t*: la serie es suave y la *t* sola declaraba tendencia con +0,1 % por sesión | doc. 04 §6.5 |
| G111 | **La racha de fatiga cuenta sesiones seguidas con la fatiga visual por encima de 7** —la de cada sesión, no una media— y es de la persona (`user_profile.fatigueStreak`): con 3 se propone acortar y con 6, dos días de descanso 🟦 | doc. 04 §6.4; doc. 10 §137 |
| G112 | **Los consejos contra la meseta son una lista en el orden del documento**; la palanca sube palabras por fijación hasta 3 y después baja la guía | doc. 04 §6.5 |
| G113 | **Varias observaciones del mismo bucket entran en una sola actualización**, que cuenta una sesión para las rachas, el sondeo y la fatiga: es lo que harán los bloques 4 y 5 de doc. 07 §7.1 | doc. 04 §6.1 |
| G114 | **`lectio.db` v6**: `session.role` y cinco tablas; la migración recibe un reloj porque es la primera que escribe filas, `seed` escribe las mismas en una base nueva, y hay **una sola lista de migraciones**, la que registra `build` y vigila la guarda | doc. 03 §4 |
| G115 | **El perfil nace con hechos calculados**: totales de las sesiones cerradas, mejor WPM y mejor comprensión solo de las medidas y dentro del análisis, racha de fatiga 0; `preferredWordsPerFixation` nace con −1, porque 1 sería el valor por defecto de hoy | doc. 03 §2.8 |
| G116 | **`fatigue_report` con la dificultad percibida y la concentración nulables**, para que la sesión corta pueda decir «no se preguntó»; decidido con la tabla vacía | doc. 03 §2.6 |
| G117 | **La v6 se completó antes de congelarla** (el prior del bucket, el WPM del sondeo anunciado, la racha de fatiga en el perfil), sin abrir una v7: no había salido de la rama | doc. 03 §2.7 y §2.8 |
| G118 | **El cierre escribe el ajuste y el estado en una transacción**, el ajuste primero, y es idempotente por el índice único: repetirlo devuelve lo guardado | doc. 03 §2.7 |
| G119 | **El historial de la curva es lo que el controlador vio** (las sesiones con ajuste observado), no todas las medidas del bucket: las anteriores a la v6 entran cuando el barrido las cierra, en orden | doc. 03 §2.7 |
| G120 | **Los nombres guardados de motivos y consejos se leen sin romper**: un motivo desconocido es `UNKNOWN`, y el resumen tiene una frase neutra para él | doc. 03 §2.7; doc. 07 §7.4 |
| G121 | **Los assets de test se fusionan después de KSP** (`mustRunAfter` en `lectio.android.room`): en una misma invocación, `MigrationTest` validaba contra el esquema anterior | doc. 03 §4 |
| G122 | **La fatiga se guarda antes del ajuste**: el resumen llama al cierre con la fatiga ya escrita, y lo aplicado no se rehace | doc. 02 §2.2 |
| G123 | **`ApplyPendingOutcomes`** aplica en orden de comienzo las sesiones cerradas sin ajuste, se detiene en la primera que falla y dice cuál, aplica cada una sin cancelación, y es único en el proceso: su cerrojo evita que dos llamadas apliquen la misma | doc. 02 §2.2 |
| G124 | **El barrido no corre al arrancar la app**: aplicaba una sesión cuyo cuestionario o fatiga se restauraban tras una muerte del proceso. Corre al pasar el inicio a primer plano —después de mirar qué retomar, porque los dos escriben el perfil— y al empezar una lectura nueva | doc. 02 §2.2 |
| G125 | **`SuggestedStart`** da el objetivo del bucket acotado a los límites de Ajustes, o el sondeo que anunció el último ajuste; barre antes las pendientes, y si el barrido falla, sugiere igual con el estado como está | doc. 07 §6 |
| G126 | **La reconstrucción del estado** parte del prior guardado y del objetivo anterior del primer ajuste; no reproduce la racha de fatiga, que es del perfil, y usa el `minWpm` de hoy | doc. 04 §6 |
| G127 | **Los totales del perfil se suman al cerrar una sesión abierta**, una sola vez; una sesión del programa nace con su nivel o no nace | doc. 03 §2.8 |
| G128 | **La fatiga se responde con once celdas, no con deslizadores**, y la subvocalización se pregunta en palabra a palabra y en grupos; las cuatro escalas en todos los modos hasta que exista la sesión corta | doc. 07 §7.3; doc. 03 §2.6 |
| G129 | **El resumen**: cabecera sin número de sesión, los tres números, retrocesos y fatiga, una frase por motivo con los números que usó el controlador, la sostenible con su ±, el sondeo, los consejos, el nivel y la propuesta de bajar; y un estado de fallo que distingue esta sesión de una anterior | doc. 07 §7.4 |
| G130 | **El dato de Benedetto et al. (2015) va con su cifra** y su etiqueta de evidencia, y el consejo de cambiar de género, sin la coletilla empírica que no tenía fuente (P2) | doc. 07 §7.4; doc. 01 §2.4 |
| G131 | **La sesión del programa es un bloque en el modo 5** con la guía del nivel, que va derecha al cuestionario; `wordsPerFixation` del nivel se congela aunque el modo 5 no lo use | doc. 07 §6 |
| G132 | **«Texto completo» es un texto de un solo trozo**, con el rango y la dificultad medidos sobre él; el nivel 9 pide dificultad **por encima** de 0,65; los niveles 1–5 no filtran el trozo por las 400–600 palabras | doc. 07 §6 |
| G133 | **La palanca de grupos (niveles 2 y 4) no actúa todavía**: en el modo 5 las zonas las deciden las fijaciones por renglón, y actuará en el bloque de grupos de la sesión de varios bloques; las pantallas lo dicen | doc. 07 §6 |
| G134 | **Una sesión del programa retomada sigue siéndolo**, con su nivel y su papel, y en ella el panel no ofrece cambiar la guía ni las palabras por fijación | doc. 07 §6 |
| G135 | **El papel va con la velocidad**: si la lectura trae su WPM, conserva su papel; si no, lo ponen juntos la sugerencia o los ajustes. Nunca sale un sondeo a una velocidad que no es la del sondeo | doc. 07 §6 |
| G136 | **El perfil no enseña el mayor WPM registrado**: su comprensión es de otra sesión (regla 2); «Entrenar» es la primera tarjeta del inicio | doc. 07 §6 y §8 |
| G137 | **El modo 1 sin marcapasos no pide sugerencia**: un sondeo necesita un ritmo impuesto; el marcapasos consulta el bucket de página con ritmo | doc. 07 §2.4 |
| G138 | **`:tools:simulator`, el módulo 38**, con tres lectores sintéticos y los criterios de §6.5 leídos 🟦 como allí se dice; los nueve pares son tests del CI con los umbrales del documento, y los seis que no se cumplen están desactivados con su cifra | doc. 04 §6.5 |
| G139 | **La vida media del ajuste, la exploración por racha y el detector de cambio** existen, están medidos y están **apagados**: ninguno cumple un par más sin romper otro | doc. 04 §6.5 |
| G140 | **Las cotas de información son de este diseño de lecturas**, no del criterio ni de cualquier estimador: leyendo más por encima de la sostenible, o con más ítems, bajan | doc. 04 §6.5; doc. 01 §2.12 |

**La revisión de cierre** (23-09-2026): seis lentes —honestidad, datos, integración del dominio, interfaz y flujo, motor y documentos— sobre el diff entero de la fase, un juez que confirmó 27 hallazgos y refutó 2, y dos agentes de arreglos. Uno grave, que ya no está: «Entrenar» barría al componerse, y con el atrás predictivo sobre el cuestionario de una sesión del programa aplicaba esa sesión sin su comprensión. Lo que decidió el código al arreglarlos:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G141 | **«Entrenar» barre al pasar a primer plano** (`ON_RESUME`), como el inicio, y nunca en la vista previa del atrás predictivo; cualquier llamador nuevo de `SuggestedStart` barre con él y tiene que cumplir la misma condición | doc. 02 §2.2 |
| G142 | **El perfil se escribe por columnas**, nunca la fila entera; cerrar una sesión y sumar sus totales van en una transacción, y abrir el nivel siguiente, guardar el progreso y subir el vigente en otra, con la subida como comparación en SQL | doc. 03 §2.8 |
| G143 | **Solo las sesiones libres y las del programa son observación**: la línea base, los experimentos y la transferencia pasan por el controlador sin observación. Así G98 es cierto en el código y no solo en el documento | doc. 04 §6.2 |
| G144 | **La página sin ritmo no anuncia sondeos** (`probesAllowed`, apagado en esa familia): sin marcapasos no se puede leer a una velocidad impuesta | doc. 04 §6.5 |
| G145 | **El WPM del sondeo respeta los límites del lector** como el objetivo: un tope de sesión por debajo del mínimo de hoy hacía fallar el barrido en cada intento | doc. 04 §6.5 |
| G146 | **Una sesión aplicada tarde ve la fatiga que había al cerrarla**, no la de las posteriores, con la misma regla que la reconstrucción | doc. 04 §6.2 |
| G147 | **`bestSustainableWpm` del nivel solo recoge sesiones que cuentan** para él y dejaron observación | doc. 03 §2.8 |
| G148 | **Cambiar en Ajustes lo que fija el nivel no cierra la sesión del programa**: la comparación de G12 se hace con la presentación del nivel aplicada, que es como se congelaría (`ReaderPresentation`) | doc. 07 §6 |
| G149 | **El resumen y la fatiga dicen que no pudieron cargar la sesión** en vez de quedarse en blanco o tumbar el proceso, y las pantallas de la fase no enseñan mensajes de excepción: la cadena va traducida y la excepción, al registro | doc. 07 §7.3 y §7.4 |
| G150 | **Con el objetivo ya en el mínimo, «Qué cambia» no dice que baja** | doc. 07 §7.4 |
| G151 | **`adaptive_update` desempata por el orden de guardado** (`rowid`) a igual instante: la primera pasada de la v6 aplica muchas sesiones en el mismo milisegundo | doc. 03 §2.7 |
| G152 | **El informe del simulador dice que el algoritmo entra** (doc. 10 §159) y cuántos pares se cumplen, en vez de lo contrario | doc. 04 §6.5 |

**Lo que la fase 5 deja abierto**, por orden de urgencia:

1. **Tu parte: probarla en el móvil.** Nada de la fase se ha visto fuera de los tests JVM, de las capturas de Robolectric y de las revisiones. Siguen A5 y doc. 10 §168–170.
2. **La línea base**, que tras A5 no basta: falta la entrada que abre una sesión de línea base y el caso de uso que la escribe en el perfil (§10, punto 2), además de la orquestación de las dos rondas (punto 3).
3. **La sesión de varios bloques** pasa a la fase 6 (doc. 07 §7.1): con ella llegan el par con y sin ORP, el bloque de grupos —la palanca de los niveles 2 y 4, que hoy no actúa— y un uso real de la escalera micro.
4. **Los criterios de aceptación del adaptativo** se cumplen en tres pares de nueve (doc. 04 §6.5). Quedan abiertos, sin decidir, más sondeos por encima de la sostenible o más ítems por sesión.
5. **El ajuste del objetivo por dificultad** de doc. 04 §5.4 no está hecho y no tiene fase.
6. **Los ViewModels del lector, «Entrenar» y el perfil no tienen arnés de tests**: lo que se pudo sacar a una pieza pura (el programa en el lector, su presentación, el plan, los estados) sí lo tiene.
7. **La racha de fatiga se escribe aparte del ajuste**: si el proceso muere entre las dos escrituras, la de esa sesión se pierde. Y un fallo determinista en el barrido bloquea los siguientes: saltarlo tras varios intentos no está decidido.
8. **Las sesiones sin familia de modo** (llegan en la fase 6): el barrido no las aplica y `upTo` sí.
9. **Menores:** las etiquetas de modo están duplicadas entre el resumen y las estadísticas (deberían subir a `:core:i18n`); el modo 1 y la importación de ficheros enseñan todavía el mensaje de una excepción, de antes de la fase; la prueba de transferencia del nivel 7 espera a la fase 8, con su consulta `transferTests()`; y los números 🟦 de la fase están en doc. 01 §2.12.

## 13. Huecos resueltos en la fase 6

> Escrito al cerrar la fase, el 24-09-2026. La fase se hizo en **cinco oleadas de agentes** —el motor de ejercicios, `lectio.db` v7 y el arnés del lector; los planes, el adaptativo por pasos y `:feature:drills`; el lector, el anfitrión, el resumen, las estadísticas y «Entrenar»; la línea base y la regla de niveles de los ejercicios; y una oleada de arreglos sobre los hallazgos de la revisión—, con **revisión adversarial de tres lentes** por tarea, mutación sobre cada arreglo con test y el CI entero en verde tras cada integración. Al final, la primera **prueba de aceptación en el emulador** desde la fase 2 (Pixel 7, API 36, APK de depuración, la app en español).
>
> **Lo que encontró el emulador y ningún test veía: nada de la fase era alcanzable.** El puente que la oleada 3 dejó para poder compilar, `app/.../navigation/PendingContracts.kt`, definía `ReaderRoute`, `ConventionalRoute`, `TrainRoute` y `HomeRoute` en el mismo paquete que el `NavHost`, y como este no importaba las de los módulos, compilaba y resolvía a las de relleno. En pantalla: «Empezar» en «Entrenar» escribía la sesión y no navegaba a ninguna parte, un paso de lectura habría dicho «pendiente» y el inicio no ofrecía ni retomar un plan ni Ejercicios. Su propia cabecera mandaba borrarlo al integrar y daba la receta; nadie lo hizo, y el CI en verde con 265 suites no podía cazarlo porque ningún test recorría el grafo con los módulos reales. Ahora sí lo hace (G199). La misma prueba encontró tres afirmaciones falsas —la evidencia del corrector citaba un pasaje de otro trozo (G208), la línea base decía que había gastado un corpus que no había tocado y un paso se llamaba de tres formas distintas (G204)—, todas arregladas.
>
> Lo de aquí es lo que decidió el código, agrupado. Las decisiones de la apertura (23-09-2026) están en la cabecera de doc. 10 y el criterio de aceptación, con su veredicto punto por punto, en doc. 08 §8. Siguen la numeración de §12, de **G153** en adelante.

**El motor de ejercicios** (`:engine:drills`):

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G153 | **Una sola escalera ponderada de Kaernbach para los ocho ejercicios**, sobre un valor interno continuo del que se presenta la casilla más cercana, con el paso ×½ cada dos reversiones hasta un cuarto de casilla 🟦. No se usa la transformada 3-abajo-1-arriba: con el paso en un cuarto de casilla se siente igual, converge al 80 % pedido y no al 79,4 %, y la tasa converge sea cual sea la pendiente del observador. Se aparta a propósito del ×0,7 de §6.1, que con pasos de 25 ms no llegaría al cuarto de casilla hasta la última reversión de la pasada | doc. 04 §8.1 |
| G154 | **Un umbral contra un extremo de la rejilla se decide con una prueba binomial unilateral al 5 %** 🟦 sobre los ensayos de esa casilla, con al menos cinco 🟦, y no con la tasa puntual: con la tasa, entre un 17 y un 29 % de las pasadas con el umbral a una casilla de un extremo se declaraban censuradas; con la prueba, menos de un 1 % | doc. 04 §8.1 |
| G155 | **La pasada para a los 70 ensayos que mueven la escalera** (50 en el campo visual, 60 en las columnas), **a las 16 reversiones** o **a los 20 ensayos marcados** 🟦. De 12 a 16 reversiones la desviación típica del umbral baja entre un 6 y un 16 % por unos 12 ensayos; de 16 a 18, menos de un 5 % por otros 6. El tiempo máximo lo pone la pantalla, no el motor | doc. 04 §8.1 |
| G156 | **La comprobación exacta de la exposición** no se hace con el `report()` del lector: cada estímulo tiene que durar los fotogramas pedidos **y**, en tiempo, lo pedido con **1,25 ms** de tolerancia 🟦, porque el redondeo al periodo declarado deja pasar medio fotograma si el display cambia de ritmo. En una serie se compara cada estímulo y no la suma. Un fotograma perdido con el estímulo ya en pantalla no lo desvía y no marca; el que lo enseña o el que lo quita, sí | doc. 04 §8.1 |
| G157 | **El periodo real de la pasada** (`drill_result.timingValid`): la mediana de los intervalos entre fotogramas de todas las fijaciones, sin los que cruzan una pausa, puede separarse un **2 %** 🟦 del declarado, con al menos **20 intervalos** 🟦. Los modos de refresco de un móvil distan un 4 % como poco y un display de 59,94 Hz se separa un 0,1 %; un 2 % son 1 ms en un umbral de 50 | doc. 04 §8.1 |
| G158 | **Cada ejercicio mueve un solo parámetro y el otro lo fija el nivel**: en la palabra objetivo, la escalera mueve la exposición y el nivel la densidad; en las columnas, la escalera mueve el ritmo y el nivel la separación. Una escalera de dos dimensiones no tiene un umbral único al 80 % | doc. 04 §8 y §8.1 |
| G159 | **Los niveles son datos** y todos son conjeturas 🟦. Los del campo visual: A una palabra, B otra enfrente, C además una sobre el punto, D grupos de dos palabras cortas, E la línea entera con **un solo** punto de fijación —no las «varias fijaciones» del dibujo de doc. 07 §4: el umbral es una excentricidad medida desde un punto—, F con 100 ms y G más densa. Los demás llevan cuatro niveles cada uno | doc. 04 §8.1; doc. 07 §4 |
| G160 | **El corte de subida de nivel (`advanceAt`) es propio de cada ejercicio y no el extremo de la rejilla** 🟦: 70 ms, 100 ms, 6,5 cifras, 5,5 letras, 10,5 de la serie, 4 del grupo, 4° y 220 ms por salto. La rejilla está hecha para medir y su extremo difícil no lo alcanza nadie al 80 %; con él como criterio, en simulación no subía de nivel nadie. El acierto no entra en la subida: con una escalera al 80 % es el 80 % por construcción | doc. 04 §8.1 |
| G161 | **«Por debajo del 70 % de forma sostenida» son dos pasadas seguidas medidas del mismo nivel** 🟦, y su único efecto es que la pantalla diga que la progresión está detenida. Una pasada puede ser un mal día; tres alargarían la espera. Nunca se baja de nivel solo | doc. 04 §8.1; doc. 07 §4 |
| G162 | **La geometría del campo visual**: grados → milímetros con la distancia → píxeles con la densidad **física** (`xdpi`); el punto de fijación al **35 % del ancho** 🟦; **tres de cada cuatro ensayos a la derecha** 🟦, uno por tanda de cuatro sorteado con semilla; los de la izquierda van a la misma excentricidad o a la mayor que cabe y **no mueven la escalera**, que es la de la derecha. `drill_result.eccentricityDeg` no es un resultado: es el tope de la derecha, y en las columnas la separación | doc. 04 §8.1 |
| G163 | **Los estímulos no delatan la respuesta por algo que no es lo que se mide**: en el elemento distinto se cambia vocal por vocal y consonante por consonante; las letras del flash excluyen las confundibles y las vocales; las cifras nunca van dos iguales seguidas; en el recuento la correcta sale tres veces y el relleno una; en las columnas **solo la casilla guiada enseña su palabra** 🟦, porque con todas a la vista la pregunta se respondería de un vistazo a cualquier ritmo. Cada ensayo sortea con su semilla derivada de la pasada y su índice, así que repetir uno marcado da otro estímulo. Las palabras salen de las 5.000 primeras formas de P7, de 3 a 8 letras y sin k ni w, con su `wordPoolId` guardado junto a la semilla | doc. 04 §8.1 |
| G164 | **El calentamiento** reparte 50 % seguimiento suave, 30 % cambios de foco cada 6 s y 20 % parpadeo (1 s de cada 4) 🟦, con el punto dibujando una figura de Lissajous de 8 × 6 s 🟦 que empieza en el centro y no salta; es una función pura del tiempo del fotograma, sin asignar memoria, y **no mide nada** | doc. 04 §8.1; doc. 10 §120 y §121 |

**`lectio.db` v7: pasos, fragmentos y ejercicios**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G165 | **El espejo del paso 0 de una sesión `READING` no es una copia pura**: conserva del paso que hubiera lo que la sesión no tiene —tipo, minutos, WPM del plan, ejercicio, preguntas y aciertos— y escribe el resto desde la sesión, en una sola regla (`SessionStepRecord.mirrorOf`) que usan Room y los dobles. Una copia pura borraba en la escritura siguiente lo que el cuestionario había guardado. Sin paso previo, el tipo sale del modo (`kindFor`), con una tabla que un test comprueba modo a modo contra el `CASE` de la migración | doc. 03 §2.4 |
| G166 | **Un paso lleva `textId` o `segmentId` solo si lee ese texto**: el calentamiento, los ejercicios y las preguntas los dejan nulos. Las consultas de la biblioteca cuentan como lectura todo paso que nombre un texto, y un paso de preguntas con texto marcaría el libro como leído | doc. 03 §2.4; doc. 05 §5.3 |
| G167 | **Las escrituras de un paso son idempotentes y transaccionales**: `completeQuestionStep`, `DrillDao.saveRun` y `CompleteWarmup` devuelven false y no escriben nada si el paso ya no estaba `PENDING`, comprobado **dentro** de la transacción; `saveStepBlock` relee el paso y la sesión y falla sin escribir si el paso se cerró o la sesión ya no está abierta. Las comprobaciones de coherencia (`SessionWriteRules`) valen igual en Room y en los dobles de los tests: un plan mal construido tiene que fallar en los dos | doc. 03 §2.4 |
| G168 | **Un paso saltado dice por qué** (`session_step.skipReason`), porque el resumen tiene que poder explicar que no hay retención: `SKIPPED_BY_READER`, `NOT_ENOUGH_ITEMS`, `NO_QUESTIONS` y `SOURCE_NOT_DONE`. Una lectura completa pero excluida del análisis reutiliza `SOURCE_NOT_DONE`; el motivo fino vive en la presentación (G190) | doc. 03 §2.4 |
| G169 | **`drill_result` guarda lo que el contrato prometía y la lista no tenía**: `thresholdCensoring` («≥ tope» / «≤ suelo» no es un número más), `stopReason`, `deviceModel` y `appVersionCode` —la práctica libre no tiene sesión de la que sacarlos— y `generatorVersion` dentro de `configJson`, porque la semilla y el `wordPoolId` solo reproducen los estímulos con los mismos algoritmos | doc. 03 §2.8; doc. 04 §8.1 |
| G170 | **La distancia ojo-pantalla y la sesión por defecto son ajustes y no van al snapshot**: no cambian cómo se presenta un texto. La distancia se guarda además en cada resultado de ejercicio, con su método. `EyeDistanceLimits`: 0 es «sin introducir» y lo demás cae entre 20 y 80 cm, porque una distancia por defecto sería inventada | doc. 03 §3; doc. 07 §9 |
| G171 | **Cada paso congela la dificultad de su trozo** (`segmentDifficultyScore`; `textDifficultyScore` sigue siendo la del libro entero) **y con qué se presentó** (`displayRefreshHz`, `powerSaveActive`). Sin ellas, «textos equiparados por dificultad» comparaba libros y no trozos. En el paso 0 de la migración el dispositivo se copia de la sesión, que hasta la v7 **era** el paso; la dificultad del trozo se queda nula, porque deducirla hoy sería inventar lo que no se congeló entonces | doc. 03 §2.4 y §6 |
| G172 | **`session_block.framePeriodNanos`** guarda el periodo de fotograma medido de cada fragmento para poder compararlo con el declarado, y **no entra en `timingValid`**, que sigue significando lo mismo: el filtro del análisis queda abierto para la fase 8. Vive en el fragmento y no en el paso, como el resto del detalle del timing | doc. 03 §2.4; doc. 02 §2.3 |
| G173 | **`activeMillis` de un paso es lo que ese paso midió**, en los cuatro tipos: la lectura, el ejercicio, el calentamiento y las preguntas. Contar solo lo presentado dejaba fuera el ejercicio, que es lo único que hoy se mide entero, y el número del perfil se comía media sesión sin decirlo | doc. 03 §2.4 |
| G174 | **`session.retentionImmediate` es una columna muerta desde la v7**: la retención vive en `session_step` (`delayBucket = MIN_10`) y en `answer`. Se queda porque `session` está publicada, y el diccionario del paquete de investigación no la ofrece como «retención» | doc. 03 §2.3 y §5 |
| G175 | **El progreso de la biblioteca, las guardas de los textos y la ventana de retomar se leen de los pasos**, no de la fila de la sesión: una sesión con plan no nombra texto ni trozo. La ventana de 30 minutos cuenta desde la **última actividad guardada** —el mayor de `startedAt`, el `endedAt` de sus fragmentos y el `completedAt` de sus pasos—, con una subconsulta y sin columna nueva | doc. 03 §2.1 y §2.3; doc. 05 §5.3 y §6; doc. 10 §103 |

**Los planes y la sesión de varios pasos**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G176 | **El reparto de trozos entre los pasos que leen** (`PlanChunks`) 🟦: los candidatos son propios antes que curados y, dentro de cada grupo, por «Seguir leyendo»; de cada texto se toma su racha de trozos sin leer seguidos. Primer intento, el paso de fijaciones toma el primer trozo disponible, el par los dos primeros seguidos que encuentre y el de grupos el siguiente; si así no hay par, segundo intento con el par primero. Dentro de un texto los trozos se leen siempre en su orden, y ningún paso relee | doc. 07 §7.1 |
| G177 | **En los niveles 1–5 el texto del nivel se elige el último** (el trozo siguiente al de los demás pasos) y **en los 6–9, el primero**: si los demás eligieran antes, podían llevarse el único texto completo que cumple el nivel | doc. 07 §6 y §7.1 |
| G178 | **Sin un texto propio con dos trozos sin leer seguidos no se ofrece la sesión completa**, porque cada texto del corpus curado es de un solo trozo y no puede dar el par. La corta sí se puede hacer solo con el corpus. El contrato decía «sin texto propio se usan curados» y no se sostiene tal cual: qué hacer con el par está sin decidir (doc. 07 §7.1) | doc. 07 §7.1; doc. 06 §2.5 |
| G179 | **El WPM y el papel se piden una vez por bucket**, con el género del texto del paso y el modo del paso: los dos pasos del par comparten bucket y salen al mismo WPM, y el lector no deja cambiarlo en ellos. **El sondeo solo cae en un paso con preguntas inmediatas**; los demás van al objetivo del bucket con papel normal, porque el motor exige que un bucket sea todo sondeo o nada | doc. 07 §7.1 |
| G180 | **Los minutos son orientativos, se guardan en el paso (`plannedMillis`) y hay una sola regla para leerlos** (`SessionStepRecord.plannedMinutes(whenMissing)`): la usan el anfitrión, el calentamiento y el tope de una pasada de ejercicio. Cada paso de lectura lee un trozo entero, dure lo que dure | doc. 07 §7.1; doc. 03 §2.4 |
| G181 | **La rotación del paso variable de la corta va por contador**, no por sorteo: el número de cortas empezadas antes decide campo visual → ejercicio de procesamiento → fijaciones, y dentro del ejercicio, cuál de los seis. Igual el orden del par en la completa, por el contador de completas | doc. 07 §7.1 y §7.2 |
| G182 | **La fila de una sesión con plan** suma palabras, caracteres, sílabas, tiempo activo, tiempo nominal y retrocesos de **todos** sus pasos, y lleva la velocidad y la comprensión **del paso del nivel**, no una media: con modos distintos una media de WPM no describe ninguno (G90), y así la velocidad de la fila va siempre con la comprensión de la misma lectura. `timingValid` es el AND de sus pasos y el jitter, el mayor. Efecto secundario aceptado: en la fila, `nominalWpm` ya no es `palabras × 60 000 / nominalMillis` | doc. 07 §7.1 |
| G183 | **Una sesión con plan es completa si ningún paso quedó abandonado**: un paso `PENDING`, o uno que lee o hace un ejercicio y no está `DONE` con `completed`. El calentamiento saltado y unas preguntas saltadas porque no había qué preguntar **no** la hacen incompleta | doc. 07 §7 |
| G184 | **La configuración congelada de cada paso** sale de los ajustes coherentes con la presentación del nivel encima; los pasos sobre página van además por `asPaged`, y **el par congela una palabra por fijación** porque el lector deduce el modo del snapshot y con más de una lo leería como grupos. En el nivel 1 el paso de grupos es, por tanto, palabra a palabra en el plan y en el lector, y toma su objetivo del bucket palabra a palabra | doc. 07 §7.1 |

**Las preguntas de un paso**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G185 | **Todo paso de preguntas pide seis ítems que puntúan como mínimo**, aunque enseñe tres: el generador local no baja de cuatro, así que pedir tres daría «sin medir» siempre. Un trozo generado antes con menos se **vuelve a generar solo con el generador local** —el remoto recibe un trozo una vez en la vida— y solo si nadie respondió aquel conjunto | doc. 06 §7 |
| G186 | **El reparto 3 + 3 son las posiciones pares y las impares del conjunto ordenado**, porque el generador ordena por tipo y las tres primeras darían los literales a la inmediata. Con cuatro ítems solo hay dos posiciones pares: la tercera inmediata sale de la primera impar y la retención queda `SKIPPED`. La trampa va con las inmediatas | doc. 06 §7 |
| G187 | **Una variante curada se enseña entera** en un paso sin retención y fuera del par: medio conjunto se perdería. En el par, cada paso enseña tres de seis también con un conjunto curado, para comparar lo mismo con lo mismo | doc. 06 §7 |
| G188 | **`questionCount` es lo que se enseña de verdad**, no lo que el plan previó: se sobrescribe al preparar el paso. Así el resumen puede decir «2 de 3» y el adaptativo sumar ítems sin contar respuestas | doc. 03 §2.4; doc. 06 §7 |
| G189 | **El suelo de cuatro ítems (G51) es de la medida y no del paso**: el resultado de un paso del par se guarda siempre —es el dato—, pero con menos de cuatro no es una medida por sí solo (`StepQuestionSplit.measuresAlone`): se enseña en recuento y no en porcentaje, y en el adaptativo entra junto con su par, como una observación de seis | doc. 06 §7; doc. 07 §7.4 y §8 |
| G190 | **Una lectura sin comprensión dice por qué**, y en la pantalla hay cinco motivos (`StepUnmeasuredReason`) que la base no distingue: la lectura no se completó, quedó excluida del análisis, el texto está reservado, no queda variante curada de calidad A sin usar, el trozo no dio preguntas, no hubo ítems bastantes o el lector las saltó. Era el único caso mudo del resumen | doc. 07 §7.4 |
| G191 | **La retención se salta con su inmediata**, en la misma escritura y con el mismo motivo, porque el anfitrión no llega nunca a un paso saltado; y **no toca la comprensión del paso de lectura**, que es la observación del adaptativo: la de retención vive en su propio paso | doc. 06 §7 |

**El adaptativo y los niveles por pasos**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G192 | **El par es una sola observación y se junta puntuando sus respuestas a la vez** (`Comprehension.of`, con los pesos por tipo y la *k* de la primera), no promediando las dos comprensiones. Es exacto en el WPM —los dos pasos se leyeron al mismo— y cuenta **una** para las ocho observaciones de la curva y para el ±; no es idéntico a dos observaciones separadas, y así queda escrito | doc. 04 §6.6 |
| G193 | **Observa el paso de lectura al que un paso de preguntas `IMMEDIATE` nombra**, se respondiera o no, o el paso 0 de una sesión de un texto. Las lecturas sin preguntas —fijaciones y grupos— no tocan ningún bucket, ni con un ajuste «no medido»: así los buckets de una sesión no cambian aunque las preguntas se salten, y el barrido es determinista | doc. 04 §6.6 |
| G194 | **Un bucket que mezclara un paso de sondeo con otro que no lo es entra como sondeo**, no como excepción: lanzar bloquearía el barrido para siempre, y tratarlo como normal movería las rachas con una comprensión leída a propósito por encima del techo. Ningún plan de hoy lo produce | doc. 04 §6.6 |
| G195 | **La racha de fatiga avanza una vez por sesión y dentro de la misma transacción que los ajustes**: cada bucket parte de la racha del perfil, todos dejan la misma y se escribe una vez. Y **la marca de «aplicada» va la última** del cierre: con ella primero, una muerte del proceso a mitad dejaba los máximos y el nivel sin reintentar | doc. 04 §6.6 |
| G196 | **Los niveles cuentan el paso `forLevel` y los máximos del perfil salen de los pasos medidos**, cada uno por su lado y con la sesión ya cerrada; la mejor comprensión toma el par junto, porque el mejor de sus dos pasos de tres ítems sería un porcentaje con una resolución que no hay | doc. 04 §6.6; doc. 03 §2.8 |
| G197 | **El texto continuo en dos columnas no alimenta la curva**, como la transferencia: es el modo 1 con `columnCount = 2`, y con renglones de unos 18 caracteres su velocidad no es la de la página libre. Va además **sin marcapasos**, pida lo que pida la navegación, para no caer en el bucket del modo 5 del programa | doc. 07 §2.4; doc. 04 §6.6 |

**Las pantallas, el anfitrión y la navegación**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G198 | **El anfitrión `TrainingSession` pregunta a la base qué paso toca al pasar a `RESUMED`**, no al componerse, porque la vista previa del atrás predictivo lo compone en `STARTED` y cerraría la sesión con el gesto a medias; no guarda nada que no esté en la base; un paso hecho vuelve a un anfitrión **nuevo** (`popUpTo` inclusive), así que atrás nunca lleva a un paso ya hecho ni hay dos anfitriones; y sin pasos pendientes cierra la sesión y la fatiga lo sustituye | doc. 02 §4; doc. 07 §7 |
| G199 | **El grafo vive en `lectioGraph`, aparte del `LectioNavHost`**, para poder armarlo en un test sin pintar pantallas, y lo vigilan dos guardas: `LectioNavGraphTest` (todos los destinos registrados, el arranque y el deep link) y `NavHostWiringTest`, que **lee el bytecode** y comprueba que cada destino lo pinta la pantalla de su módulo. En el fuente el fallo del puente era invisible; en la clase, la llamada apunta a otro sitio. De ahí la regla: **ninguna `Route` de un `:feature:*` puede tener homónima en `app.lectio.trainer.navigation`** | doc. 02 §4 |
| G200 | **Salir de un paso de lectura o del modo 1, confirmado, cierra la sesión entera** y vuelve al inicio; si el paso llegó a leerse se cierra antes, incompleto, para que lo leído no quede como un paso pendiente de una sesión cerrada. **Salir de un ejercicio o del calentamiento vuelve al anfitrión**, que los ofrece otra vez: no dejan nada guardado y se repiten enteros | doc. 02 §4; doc. 07 §7 |
| G201 | **En un paso de una sesión con plan nada congelado cambia a mitad** (`StepLocks`): no hay G12. El panel no ofrece ORP, guía, temporización, letra, tema, palabras por fijación ni fijaciones por renglón, y dice por qué; los atajos y los gestos tampoco los piden; volver de Ajustes no reabre nada; y en los dos pasos del par tampoco se cambia la velocidad | doc. 07 §2.6, §2.7 y §7 |
| G202 | **Los avisos previos salen en la primera lectura de la sesión**, deducida de los pasos guardados y no de una bandera en memoria, y además en el paso en que el ahorro de batería marca la sesión. **El refresco de la fila lo escribe la primera lectura**, no «Entrenar», que abrió la sesión sin pedir el modo de más refresco; que un paso posterior se presente con otro no queda escrito, porque el paso no guarda refresco | doc. 02 §2.2 |
| G203 | **El hueco entre las dos columnas es un cuadratín de la letra de la página (18 dp)** 🟦 y **la línea en blanco entre párrafos nunca abre una columna ni una página**: se queda al final de la anterior. Sin eso, la columna de la derecha empezaba un renglón más abajo y una página podía salir en blanco. Vale también para las páginas de una columna | doc. 07 §2.4 |
| G204 | **Un paso del plan se llama igual en las tres pantallas** (`planStepName`, en `:core:ui`): «Entrenar», el anfitrión y el resumen. Y el paso de grupos se llama por lo que presenta —«Palabra a palabra» con una palabra por fijación, «Grupos de N palabras» con dos o más—, porque en el nivel 1 no hay grupos que enseñar. El precio, aceptado, es que el resumen pierde el modo del paso del texto del nivel, que sigue visible en su tarjeta y en las estadísticas | doc. 07 §7.1 |
| G205 | **El bloque de una pasada de ejercicio dura como mucho los minutos que el plan puso a su paso**, leídos de la fila y no de una constante ni de la ruta: los mismos que el anfitrión anuncia. Un paso de ejercicio sin minutos se queda con 3 🟦. En la práctica libre no hay tope: la escalera para sola. Y **`BlockKind.COLUMNS` se queda sin productor a propósito**: la lectura en dos columnas se abre desde Ejercicios y no es un paso de ningún plan; el día que un plan lo programe hay que revisar lo que la sesión dura | doc. 07 §4 y §4.1 |
| G206 | **El resumen de una sesión con plan lee sus pasos**, y «Qué cambia» tiene **un apartado por bucket** que la sesión tocó, no uno solo. Cada lectura sale con su WPM y su comprensión juntos o con el motivo de que no la haya (G190); el par, en recuentos, con el aviso de que tres preguntas no permiten comparar y, si su texto es propio, de que no cuenta para el experimento C | doc. 07 §7.4 |
| G207 | **Las estadísticas promedian lecturas —los pasos que leen— y no filas de sesión**, cada una en su modo con su propia exclusión, y las del par van aparte en recuento. Y **el texto en dos columnas se separa de la lectura convencional** en las medias y en el recuento: comparten `mode`, así que sin el filtro una séptima condición se promediaba con la de control y deshacía G90 | doc. 07 §8 |
| G208 | **La evidencia de la corrección se recorta sobre el trozo que se leyó y no sobre el documento**, porque `sourceCharStart`/`sourceCharEnd` son índices del **cuerpo del trozo** sin `trim`, que es literalmente la cadena que recibió el generador. Era un fallo de la fase 3 que solo se veía fuera del primer trozo, y que la fase 6 destapó al leer trozos que no son el primero. Va además acotada a **220 caracteres** 🟦, cortada en frontera de palabra, en el estado y no en la pantalla, para que un solo mecanismo se pueda probar | doc. 06 §2.2; doc. 07 §7 |

**La línea base**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G209 | **Qué textos lee cada ronda sale de lo que queda sin leer entre los reservados** —dos de géneros distintos, en orden estable por género e identificador—, no de una lista de identificadores: **el corpus no lleva ese dato** (`reservedFor: BASELINE` y nada más), así que la pareja que la prosa anterior anunciaba era algo que el código no podía cumplir. Con el corpus del MVP eso deja `div-002` y `nar-004` la primera ronda y `div-004` y `nar-005` la segunda *(decisión de quien integró)* | doc. 07 §6; doc. 10 §84 y §85; doc. 06 §2.2 |
| G210 | **Empezar a leer un texto reservado ya lo gasta**: el paso del modo 1 se marca al abrirse (`markStepStarted`), porque media lectura contamina la medida inicial igual que una entera y sin esa marca el modo 1 no dejaba rastro hasta «he terminado». La consecuencia incómoda —hoy, sin A5, dos pasadas dejarían el corpus sin línea base posible— se avisa en la tarjeta antes de empezar, en vez de bloquear | doc. 07 §6; doc. 10 §84 |
| G211 | **Las dos variantes del texto se enseñan a la vez, variante a variante y con una sola trampa**, la de la primera: dos medirían lo mismo dos veces (G61) y darían dos avisos por un solo indicio. El `questionSetId` del paso es el de la primera, que es la referencia; el orden por bloques es obligado, porque el `orderIndex` se repite entre conjuntos | doc. 06 §2.4 y §7 |
| G212 | **La línea base del perfil es la media de los WPM reales de las dos lecturas y la media de sus comprensiones brutas** 🟦. Ningún documento fijaba la agregación; el prior de la curva parte de un solo número y los dos textos tienen que pesar igual para que las dos rondas sean comparables | doc. 01 §2.13; doc. 03 §2.8 |
| G213 | **«Se entrenó entre las dos rondas» no se guarda en ninguna columna**: se deduce de las sesiones que hay en medio, cada una con su `startedAt` y su `plannedBy`. Una columna que lo repitiera podría acabar diciendo lo contrario que ellas, y además evita una v8 | doc. 07 §6; doc. 10 §85 |
| G214 | **El perfil conserva la primera ronda medida y la segunda no la sustituye**, y lo decide la base (`WHERE baselineMeasuredAt IS NULL`), no lo leído en memoria: así la escritura es idempotente y resiste dos cierres a la vez. El resultado de la segunda vive en sus pasos, que es donde se compara con la primera | doc. 03 §2.8; doc. 10 §85 |
| G215 | **El `Purpose` de un paso sale de `session.plannedBy` y no de `planKind`**, con la misma función que usa la navegación: `plannedBy` dice **por qué** existe la sesión, que es lo que la regla de oro necesita, y vale ya para la transferencia y los experimentos | doc. 06 §1 |
| G216 | **Un plan puede no tener paso del nivel**: en la línea base no lo hay, así que `levelStep` es nulable, el invariante depende de la clase de plan y aparece `principal` —la primera lectura—, de donde la fila toma género, dificultad, configuración, WPM de partida y papel. Su fila va con **WPM pedido 0**, como una lectura libre del modo 1, y sin comprensión: una línea base son dos lecturas y ninguna es «la» de la sesión | doc. 07 §6; doc. 03 §2.3 |

**El acierto de los ejercicios y las guardas del build**:

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G217 | **Dos aciertos, y cada uno para lo suyo**: el que se guarda y se enseña es el de **todos** los ensayos que cuentan, y el que decide la parada de la progresión es el de los que **mueven la escalera** (`staircaseTrialCount`, `staircaseCorrectCount`, en recuentos y no en tasa). El corte del 70 % está calibrado contra una escalera que converge al 80 %, no contra una media de dos condiciones: con la izquierda dentro, el acierto de una pasada normal del campo visual ronda el 0,69 🟦 y nadie subiría nunca de nivel *(decisión de quien integró, 24-09-2026)* | doc. 04 §8 y §8.1; doc. 03 §2.8; doc. 07 §4 |
| G218 | **Sin un solo ensayo que mueva la escalera no hay tasa**: `staircaseAccuracy` es nulable, la pasada no detiene la progresión y **tampoco borra** la parada que dejaron las dos anteriores, porque la ventana son las dos últimas pasadas **medidas**. Un cero habría detenido la progresión con una pasada que no dice nada (P1) | doc. 04 §8.1 |
| G219 | **La guarda de la regla 4 mira `src/main` entero** de cada `:engine:*`, del lector, de los ejercicios, del cuestionario y de todo `:core:ui`, **falla si no encuentra ningún fichero** —un módulo que la registra y no aporta nada es la guarda pasando en silencio— y vigila además `sleep(`, `SystemClock`, `postDelayed`, `Timer(` e `Instant.now(`. Probada en negativo tres veces | doc. 02 §3.1 y §6 |
| G220 | **El bucle de fotograma sube a `:core:ui`** con una interfaz (`FrameAdvancer`) que sirve igual al `PresentationClock` del lector y al `TrialRun` de un ensayo, que envuelve su reloj y mide las fijaciones: así el bucle sigue en un solo sitio y los ejercicios presentan con el mismo que el lector. Y **la lectura comprueba el periodo de fotograma real** (`FramePeriodCheck`, en `:engine:scheduling`), lo que el jitter no ve, porque el jitter se mide contra el periodo declarado | doc. 02 §2.2 y §2.3 |

**Lo que la fase 6 supera de las fases anteriores.** **G131** (la sesión del programa es un bloque en el modo 5) ya no vale: «Entrenar» ofrece la completa y la corta, y esa sesión de un bloque desaparece (G176-G184). **G133** se cierra por fuera y sigue abierto por dentro: hay paso de grupos, pero no mide el nivel (punto 3 de abajo). De «Lo que la fase 5 deja abierto» quedan hechos el punto 2 —la línea base ya tiene su entrada y su escritura en el perfil (G209-G216); lo que falta es A5—, el punto 3 —la sesión de varios bloques—, el punto 6 en la parte del lector —`ReaderViewModel` y `ConventionalViewModel` tienen arnés, y «Entrenar» y el perfil siguen sin él—, el punto 7 en su primera mitad —la racha de fatiga va ya en la transacción del ajuste (G195); saltar una sesión que falla en el barrido sigue sin decidir— y el punto 8: el barrido recoge las sesiones por sus pasos aunque la fila no tenga familia de modo (G193). De la fase 4 queda hecho el punto 7 de su lista en la parte de `answer.blockId`: lo que ata una respuesta a su lectura es ahora `answer.stepIndex`, no el bloque (doc. 03 §2.5).

**Lo que la fase 6 deja abierto**, por orden de urgencia:

1. **Tu parte.** La fase se ha recorrido entera en el **emulador** (una completa, una corta, la línea base, los ejercicios y las tres formas de retomar), pero no en tu móvil, que es lo que pide el criterio de doc. 08 §8. Siguen **A5** —sin ella la línea base no puede medir nada—, leer un PDF tuyo (fase 2) y doc. 10 §168–170.
2. **El par no puede leer textos curados**, así que hoy el experimento C **no tiene fuente de datos** con el corpus del MVP: la completa lee el par sobre un texto propio, con preguntas generadas, y la regla de oro lo deja fuera. Hay que decidir si el par admite dos curados de la misma familia de género o si C se retira de la v1 (doc. 06 §2.5, doc. 07 §7.1, doc. 08 §3).
3. **G133 se cierra solo por fuera.** La palanca de grupos de los niveles 2 y 4 actúa en el paso de grupos de la completa, que **no lleva preguntas**; el paso cuya comprensión desbloquea el nivel es el del modo 5, donde `wordsPerFixation` no hace nada, y la corta no tiene paso de grupos. El criterio de esos dos niveles no mide la palanca que los define, y las pantallas lo dicen en vez de fingir lo contrario.
4. **Los números de la fase son conjeturas 🟦** (doc. 01 §2.13): los cortes de subida, las escaleras por defecto, el 0,69 del campo visual, la geometría, el hueco entre columnas, el calentamiento y los 220 caracteres de la evidencia. Ninguno está medido sobre este lector.
5. **Nada recorre la app componiendo pantallas.** `NavHostWiringTest` dice qué pantalla atiende cada destino y `LectioNavGraphTest` que el grafo está completo, pero `:app` no tiene arnés de Hilt: una `Route` que se caiga al componerse sigue siendo cosa del emulador. Y los `onStepDone`/`onStartSession` con valor por defecto (`ReaderRoute`, `ConventionalRoute`, `ComprehensionRoute`, `ProfileRoute`) pueden quedarse sin conectar en silencio, que es la otra mitad del fallo del puente.
6. **La fase 8 tiene que decidir qué hace con `session_block.framePeriodNanos`**: filtrar las lecturas cuyo periodo medido se separe del declarado, o decir que no lo hace, como ya arrastra con la precondición del experimento D (G63).
7. **Menores:** `scripts/timing/timing_check.py` no lee los tres campos nuevos de la cabecera de calibración, que imprime el informe y lee una persona; el tiempo de respuesta de un ensayo lleva dentro el desfase máscara → pregunta, que no está medido ni es constante; una lectura **libre** no congela la dificultad de su trozo, porque su paso 0 es espejo de una fila que solo guarda la del texto; el aviso de TalkBack de doc. 07 §10 sigue sin hacer, y ahora lo arrastran las fases 2, 4 y 6; y en la pantalla de pegar texto el campo del cuerpo se acotó a 320 dp 🟦 para que «Guardar y leer» quepa, una cifra de diseño sin medir.
---

## 14. Huecos resueltos en la fase 7

> Escrito el 24-09-2026, con la capa 0 de la fase en verde en el CI. Al abrirla se preguntaron **cuatro** que bloqueaban —la versión de `lectio.db`, el reparto de la variante C, «Borrar» y la banda de confianza— más §96, §127 y §173, por compuestas; las otras once se aplicaron con su recomendación (doc. 10, cabecera). Lo de aquí es lo que decidió el código. Siguen la numeración de §13 —la fase 6, que llegó hasta G220—, de G221 en adelante.

**Las ventanas y quién sirve sus preguntas**

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G221 | **La identidad de una sonda va en `generatorVersion`**, no en `variant`. `stableIdOf` deriva el identificador de `generatorId:generatorVersion:segmentHash:variant` y **la semilla no entra**: sin marca, la sonda comparte fila con la prueba inmediata, `persist` devuelve la vieja y la sonda acaba preguntando lo que el lector respondió al terminar de leer. Se marca ahí y no en `variant` para dejar ese campo limpio como la A, la B y la C del corpus | doc. 06 §7; doc. 10 §97 |
| G222 | **La sal y la marca de cada ventana son literales escritos a mano**, nunca `ordinal` ni `name`, y van juntas en `RetentionWindow` para que no puedan divergir. Las dos acaban guardadas —la sal en los ítems que preguntó, la marca dentro del identificador—, así que reordenar o renombrar un valor de `DelayBucket` dejaría huérfanas las sondas ya respondidas | doc. 06 §7 |
| G223 | **Una sonda sin ventana —nula o `IMMEDIATE`— no se mide.** Un conjunto sin ventana no se distingue del de la otra: es preferible decir «sin medir» a servir dos veces lo mismo creyendo que son dos medidas | doc. 00 P1 |
| G224 | **La sonda no pasa por `QuestionSetCache`: ni lee ni escribe.** Lo cacheado para ese segmento es el conjunto de la prueba inmediata, y escribir le cambiaría las preguntas a la siguiente lectura del mismo trozo. `firstSuccess` dejó de cachear y el `store` se movió a `forTraining` | doc. 06 §7 |
| G225 | **Entrenando no se sirve nunca el conjunto de una sonda**, aunque sea lo que hay en la caché: desde que cada ventana tiene conjunto propio hay más de uno por segmento, y la caché busca por el hash sin saber de propósitos. Si lo sirviera, la sonda mediría la lectura de ayer | doc. 06 §7 |
| G226 | **`Purpose.requiresCurated` y `QuestionResolver.forSegment` pasan a `when` exhaustivos.** Con el `!=` anterior, un propósito nuevo heredaba «exige curado» por descuido y el resolutor lo mandaba en silencio al camino de entrenamiento | doc. 06 §1; `CLAUDE.md` regla 8 |
| G227 | **`RETENTION` queda barrado de los textos reservados**, junto a `TRAINING`. El código no lo garantizaba: para un texto reservado que no esté en el corpus —huella que no casa, reserva sobre un texto propio— la sonda caía en las preguntas generadas y las gastaba contra un texto que la línea base necesita virgen | doc. 06 §2.2 |
| G228 | **En texto curado la sonda devuelve `null`, y se comprueba con `CuratedSource.find`, nunca con `findUnused`**: lo único que se quiere saber es si el segmento está en el corpus, y pedir una variante sin usar es el primer paso para gastarla | doc. 06 §2.4 y §7 |
| G229 | **«La variante C no existe todavía» es un motivo propio** (`NO_PARALLEL_VARIANT`) y se elige **antes** que «no quedan curadas sin usar»: no es lo mismo haber gastado las variantes que no haberlas escrito nunca | doc. 06 §7; doc. 07 §8.3 |
| G230 | **La pantalla de comprensión no abre sondas diferidas todavía.** `correct()` escribe la comprensión y la velocidad efectiva **en la fila de la sesión**: una sonda que pasara por ahí taparía la medida del día de la lectura con la de siete días después. Lo que una sonda necesita primero no es un argumento de navegación, es su fila en `retention_probe` | doc. 03 §2.5; `CLAUDE.md` regla 2 |

**La tabla `retention_probe`** (escrita, **sin cablear a `@Database`**: es de la v8)

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G231 | **La entidad va en su propio fichero.** `QuestionEntities.kt` declara que sus tres tablas nacen en la v4 y son «las preguntas y lo que se responde»; una sonda no es ninguna de las dos: es la cita de una medida futura, y nace en la v8. Deja el diff de la v8 autocontenido, como hizo la fase 5 con `AdaptiveEntities.kt` | doc. 03 §2.5 |
| G232 | **Un solo índice, el único compuesto `(originSessionId, delayBucket)`**, que sustituye al `Index("originSessionId")` del documento en vez de sumarse: el compuesto empieza por esa columna, así que sirve igual para «las sondas de esta sesión». Quien escriba la v8 tiene que crear **uno**, o `MigrationTest` fallará al comparar con el esquema exportado | doc. 03 §2.5 y §4 |
| G233 | **`score` sigue siendo nulable aunque `completedAt` esté puesto**: una sonda respondida cuyos ítems no puntúan se respondió y no midió nada, que es «sin medir» y no un cero. Y el suelo de cuatro ítems de G51 se documenta **donde actúa**, en `LocalHeuristicGenerator`, no al puntuar: `Comprehension.of` solo devuelve null con cero ítems que puntúen | doc. 00 P1; doc. 09 G51 |
| G234 | **`insert` usa `ABORT`, no `REPLACE`**, y el DAO ofrece `probeFor(sessionId, bucket)` para mirar antes: `REPLACE` borraría el `completedAt` y el `score` de una sonda ya respondida si el cierre de la sesión se repitiera, y la curva perdería un punto medido | doc. 03 §2.5 |
| G235 | **`observeCurvePoints` devuelve una fila por sonda**, no un `GROUP BY` con la media por ventana —el agrupado «aparte» de una sonda fuera de plazo depende del retraso efectivo, que en SQL no se calcula—, y **hace `JOIN` con `session` filtrando `excludedFromAnalysis = 0`**, que es G57 | doc. 06 §7; doc. 09 G57; `.claude/rules/room.md` |
| G236 | **`due(now)` es `suspend` y recibe el instante; `observePending()` es `Flow` y no lo recibe.** Un `:now` fijado al suscribirse envejecería sin que la consulta se reejecutara y las sondas se verían tarde | doc. 03 §6 |
| G237 | **El retraso efectivo se deriva y no se guarda**: `(completedAt − scheduledFor) + nominal(delayBucket)`. La exactitud queda como **contrato escrito** en el KDoc de `scheduledFor` —el origen es el fin de la lectura, nunca un reloj leído al programar, y la fila no se reescribe—, porque nada en la tabla lo detectaría si se incumple | doc. 06 §7 |
| G238 | **`originBlockId` es anticipación declarada, no requisito de hoy.** La fila 9 de doc. 07 §7.1 es de la sesión de 27 minutos, que se fue a la fase 6; justificar la columna con esa cita sería afirmar de más. Se mantiene porque hoy es gratis —la tabla no existe en ninguna base— y después sería una migración sobre sondas cuyo bloque ya no se puede recuperar | doc. 07 §7.1; doc. 08 §8 |
| G239 | **La sonda no guarda identificador de fórmula: lo hereda de su sesión** (`originSessionId → session.scoreFormulaId`). Su escala bruta no depende de ninguna fórmula elegible; lo que hay que poder nombrar dentro de seis meses es con qué se convirtió en una cifra presentable | doc. 04 §7.1 y §7.2 |

**El corpus y el cierre de A5**

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G240 | **La recarga recalifica en los dos sentidos**: además de añadir los conjuntos que faltan, vuelve a persistir los que están con una calidad distinta de la que trae el fichero. Sube el que llega revisado y **baja** el que deja de estar firmado, porque lo guardado tiene que decir lo que el fichero es hoy. Es el único camino por el que se cumple lo que `CLAUDE.md` promete del cierre de A5: copiar los ficheros a `docs/corpus/aceptados` y que cada conjunto suba a A **sin tocar código** | doc. 06 §2.2 y §2.4 |
| G241 | **Un conjunto ya respondido no se recalifica**, y el recuento sale de lo que devuelve `persist`, no de lo que se le pidió. Sus respuestas se tomaron con esa vara y reescribirla convertiría una medida en otra; no se pierde nada, porque la calidad A solo manda para `findUnused`, que además exige que el conjunto esté sin usar | doc. 06 §1 y §2.2 |
| G242 | **`QuestionDao.findUnused` ordena por `variant, createdAt DESC`** (antes ascendente), así que entre dos revisiones sin responder de una misma variante sirve la **nueva** y no la que la revisión venía a corregir. Elegida frente a descartar la anterior, que exigiría un borrado en la fase que sacó «Borrar» hasta especificarlo | doc. 06 §1 y §2.2 |
| G243 | **El cuerpo y los metadatos del texto curado no se refrescan en la recarga**: solo se miran los conjuntos. La consecuencia con nombre es `reservedFor` —si un fichero cambia su reserva, un móvil que ya lo importó se queda con la de antes—, y se asume a sabiendas porque la alternativa era inventar un `update` de texto sin especificar | doc. 06 §2.2 |
| G244 | **`CorpusLoad.Updated` gana `requalified`, sin valor por defecto**, más `changed = added + requalified`. Sin valor por defecto porque un recuento que se puede omitir es como se esconde un descuadre; `requalified` y no `upgraded` porque el filtro es simétrico | doc. 06 §2.2 |

**La banda de confianza**

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G245 | **El tope de la banda es una constante propia, `MAX_PREDICT_ERROR = 1,0`**, y no se reutiliza `MAX_ERROR = 2000`: aquella es el ancho de la escala de velocidades y la comprensión vive en 0..1. Mezclarlas sería un error silencioso el día que alguien recorte con la que no toca | doc. 07 §8.1 |
| G246 | **Con la covarianza no definida positiva se devuelve el tope, nunca 0**, igual que `sustainableWpmError`: no saber no es «±0». El caso NaN es real, no defensivo: con el gradiente anulado, algún término multiplica 0 por infinito | doc. 00 P1; doc. 04 §6.2 |
| G247 | **`predictError` y `sustainableWpmError` son UNA sigma** (≈68 %); el factor lo pone quien dibuja (≈1,96 para el 95 %), y una leyenda que etiquete `±predictError` como «95 %» estaría afirmando de más. Los dos salen de la misma covarianza y tienen que leerse en la misma escala, o el perfil y el gráfico prometerían cosas distintas con el mismo número | doc. 07 §7.4 y §8.1; doc. 10 §125 |
| G248 | **La curva se reconstruye desde `adaptive_state` (`fittedCurve` / `curveOnly`) y esa reconstrucción viene explícitamente SIN banda**, con `hasErrorBand` en falso y los dos errores en su tope. `adaptive_state` congela la terna y **no la covarianza**: entre no dibujar la curva que gobierna el entrenamiento y dibujarla con una banda inventada, se dibuja la curva de verdad y se dice que de la banda no se sabe. El tope nunca se pinta como banda | doc. 03 §2.7 y §6; doc. 10 §125 |
| G249 | **El test de recuperación de w50 cuenta fallos en vez de exigir que no haya ninguno.** La semilla de los tests de propiedad la fija el proyecto entero —`lectio.jvm.engine` pone `kotest.proptest.default.seed`—, así que las cuarenta curvas son siempre las mismas y con ellas el 8 % se cumple; **con otra semilla no**, y eso se comprobó sorteando otra tanda. El 8 % no es una propiedad del ajuste sino de esas cuarenta curvas, y debajo está el límite de información que doc. 04 §6.5 ya escribió: con seis ítems por observación no da para más. El tope de cuatro de cuarenta es una **cota puesta a mano**, no una tasa medida, y el mensaje imprime el recuento para que la próxima salga del dato | doc. 04 §6.5; `.claude/rules/tests.md` |

**Las capas B, C y G** (24-09-2026, tras traer `main` con las fases 5 y 6)

| # | Qué decide | Dónde quedó escrito |
|---|---|---|
| G250 | **La v8 no toca nada más que crear `retention_probe`.** Nace vacía, así que no hay filas antiguas que rellenar ni centinela que poner, como pasó con las tres tablas de la v4. El `8.json` lo escribe KSP al compilar: el CI lo genera para su pasada pero **no queda en git**, así que hay que compilar una vez en una máquina con Gradle y comprometerlo, o la v8 → v9 se quedará sin esquema contra el que validar | doc. 03 §4 |
| G251 | **La fase 7 programa solo las dos ventanas largas**, 24 h y 7 días. La inmediata la responde el lector al terminar el paso y la de diez minutos la sirve la propia sesión, con el reparto 3 + 3 que trajo la fase 6 (`StepQuestionSplit`): ninguna de las dos sobrevive a la sesión, y eso es justo lo que distingue una sonda de una pregunta. Deja sin efecto la mitad de la decisión de apertura que mandaba los 6 ítems de la C enteros a las 24 h *porque la de 10 min no tenía sitio*: ya lo tiene | doc. 06 §7; doc. 07 §7.1 |
| G252 | **Sobre un texto del corpus no se programa ninguna sonda**, en vez de programarla y que al abrirse diga «sin medir». A las ventanas largas les tocaría la variante C, que no está escrita: dar la cita igualmente sería avisar al lector de una prueba que no puede medir nada | doc. 06 §7 y §2.4 |
| G253 | **El resultado de programar es un tipo con cuatro casos, no un booleano** (`RetentionPlan`): los tres «no» —texto curado, apagadas, sin conjunto que preguntar— se dicen distinto en el resumen, y decir el que no es hace creer que la app hizo algo que no hizo | doc. 00 P1 |
| G254 | **El plazo cuenta desde el fin de la lectura**, nunca desde el reloj de quien programa. Es el contrato del que depende que el retraso efectivo de doc. 06 §7 se pueda derivar sin guardarlo (G229), y nada en la tabla lo detectaría si se incumpliera | doc. 06 §7 |
| G255 | **La base de WorkManager queda fuera del respaldo y de la transferencia entre dispositivos**, y no por tamaño como `timing.db`: la cola de trabajos de otro móvil no significa nada en este, porque sus filas llevan instantes de disparo contra otro reloj. La cita vive en `retention_probe`, que sí viaja, y la cola se repone desde esas filas (`RescheduleRetention`). Una sonda vencida se reencola con **su instante original**: no se adelanta para que parezca puntual, porque el retraso real es el dato | doc. 03 §5.1; doc. 06 §7 |
| G256 | **En el CSV, una celda vacía es «no hay dato» y nunca un cero**, y los decimales llevan punto con `Locale.ROOT`: con el móvil en español la coma decimal partiría la columna en dos. Y una fila que no case con su cabecera **no se escribe**, porque desplazaría en silencio todas las columnas de la derecha | doc. 03 §5 |
| G257 | **La regla 2 en un fichero de datos se cumple sin quitar filas.** Se exporta todo, también las sesiones sin comprensión —quitarlas sesgaría el fichero, porque se irían las lecturas libres, que son la mayoría—, y lo que impide leer un WPM como validado es la columna `comprehension_measured`, la celda vacía y el `README` | doc. 00 P1; doc. 03 §5 |
| G258 | **El diccionario de variables tiene su propio test contra las ocho frases prohibidas.** El barrido de honestidad recorre los `strings.xml` y el corpus, no el código fuente, así que ese texto —que es prosa de cara al usuario— no lo vería nadie | doc. 00 §4 |

**Abierto al cerrar la capa 0**, por orden de urgencia:

1. **La v8 no se puede escribir todavía.** La entidad, el record y el DAO están; falta cablearlos a `@Database`, subir `VERSION`, la migración 7→8, su test y el `8.json`. Espera a que la fase 6 fusione su v7, y el `8.json` solo lo produce KSP al compilar.
2. **Persistir la covarianza en `adaptive_state`** —seis reales por simétrica, o su Cholesky— es lo único que dejaría reconstruir curva **y** banda desde el estado guardado. Es la diferencia entre «la banda del ajuste que gobierna» y «la de un ajuste parecido hecho con los puntos del gráfico». No se decide aquí porque es un cambio de esquema y las dos versiones siguientes están comprometidas.
3. **Nadie ha mirado el respaldo con WorkManager dentro.** `backup_rules.xml` y `data_extraction_rules.xml` excluyen `cache/`, `timing.db` y los textos; la base que `androidx.work` se crea sola viajaría al restaurar o al cambiar de móvil, con la cola de trabajos de otro dispositivo.
4. **El `README.md` del paquete de investigación queda fuera del barrido de honestidad**: `:core:i18n` solo declara como entradas los `strings.xml` y el corpus, y ese README es prosa de cara al usuario que puede afirmar cosas.
5. **`checkPresentationTiming` no cubre los módulos nuevos**: solo se registra en los diez `:engine:*` y en `:feature:reader`. Un `currentTimeMillis` en `:data:export` o en el planificador de sondas pasaría el CI entero.