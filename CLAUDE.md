# Lectio Trainer

Entrenador de lectura para Android (Kotlin 2.x + Jetpack Compose + Material 3).
**No es un lector RSVP**: es un instrumento de medida sobre un solo usuario (N=1).
Diseño completo en `docs/00`–`docs/11`. Antes de proponer una función, mira si ya
está especificada: casi siempre lo está.

## Mapa de la especificación

Son ~35.000 palabras: lee la sección que necesites, no los doce documentos enteros.

| Doc | Qué hay |
|---|---|
| `docs/00` | Principios P1–P5, frases prohibidas (§4), glosario (§6) |
| `docs/01` | Por característica: 🟩 evidencia, 🟨 propuesta de Campayo, 🟦 hipótesis de la app |
| `docs/02` | Stack, capas, módulos (§3), subsistema de timing (§2.3), rendimiento (§5), CI (§6) |
| `docs/03` | Entidades Room, `SessionConfigSnapshot`, ajustes Proto (§3), migraciones (§4), exportación (§5) |
| `docs/04` | Tokenizador y sílabas, RSVP, ORP, agrupación, dificultad, adaptativo (§6), métricas (§7) |
| `docs/05` | Ingesta PDF/EPUB/TXT/MD, limpiadores, pantalla de revisión, fixtures |
| `docs/06` | Generadores de preguntas, `QuestionResolver`, corpus curado, retención |
| `docs/07` | Pantalla de lectura, controles, modos, niveles, sesión, dashboard, ajustes, i18n |
| `docs/08` | Experimentos, transferencia, tests (§6), verificación de timing (§7), **plan por fases (§8)** |
| `docs/09` | Dos revisiones (H1–H13, la segunda en §7) y lo que resolvió cada fase: §8 la 1, §9 la 2 |
| `docs/10` | Cuestionario de 180 decisiones; las 🔴 bloquean la fase 1 |
| `docs/11` | Configuración de Claude Code y flujo de trabajo por fases |

## Reglas duras

1. **`engine/**` y `domain/**` no importan Android.** Ni `android.*`, ni
   `androidx.*`, ni `Context`. Son módulos `kotlin("jvm")`. Si algo necesita
   Android, va en `data/` o en `feature/`.
2. **Ningún WPM de resultado se muestra sin su comprensión.** Resúmenes,
   estadísticas, gráficos, informes y notificaciones: si la comprensión no se
   midió, se dice "sin medir" (`docs/00` P1). El WPM objetivo o en curso del
   lector, los controles y los ajustes sí puede verse solo (`docs/10` §179a).
3. **Nada de `fallbackToDestructiveMigration()`.** Los datos del usuario son
   meses de entrenamiento irreemplazables. Cada cambio de esquema lleva su
   `Migration` y su test.
4. **Nada de `delay()` ni `Thread.sleep()` para temporizar la presentación.**
   El timing se hace con `withFrameNanos` y una línea temporal absoluta que
   cuantiza **instantes**, no duraciones (`docs/02` §2.3). Medir con
   `System.nanoTime`, nunca `currentTimeMillis`.
5. **Las afirmaciones prohibidas de `docs/00` §4 no aparecen en ninguna
   cadena de texto.** Hay un test que lo comprueba (`ForbiddenClaimsTest`).
6. **Cada sesión guarda su configuración congelada.** Si añades un ajuste que
   afecta a la presentación, va también a `SessionConfigSnapshot` con su
   migración y su centinela para las filas antiguas.
7. **Permiso `INTERNET` solo en `qgen/remote`.** El manifiesto de `app` no lo declara.
8. **Línea base, transferencia y experimentos solo usan preguntas del corpus
   curado** (`docs/06` §1), nunca preguntas generadas automáticamente.

## Comandos

El daemon de Gradle corre sobre Java 21, fijado en `gradle/gradle-daemon-jvm.properties` (lo
provisiona Gradle si falta). El wrapper arranca con cualquier Java 17+ del `JAVA_HOME` o del PATH,
pero un `JAVA_HOME` que apunte a una ruta rota lo impide. El SDK lo localiza `local.properties`.

```bash
./gradlew :engine:rsvp:test              # tests de un motor (JVM, segundos)
./gradlew testDebugUnitTest              # todos los tests unitarios; en los módulos JVM es alias de `test`
./gradlew detekt ktlintCheck             # estilo; `ktlintFormat` corrige lo que puede
./gradlew koverVerify                    # 85 % de líneas en cada :engine:* (docs/10 §154b)
./gradlew :app:assembleDebug             # APK
./gradlew :core:database:testDebugUnitTest --tests '*Migration*'   # desde la primera entidad
./gradlew verifyRoborazziDebug           # capturas de cada :feature:* contra su src/test/screenshots
./gradlew recordRoborazziDebug           # regrabarlas tras un cambio visual deliberado; el PNG va al commit
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py selftest   # análisis de timing (docs/timing-verification.md)
./gradlew validateCorpus                 # valida el corpus curado (docs/06 §2.3); -Pcorpus= un fichero
```

`validateCorpus` **no entra en el CI**: mientras se escribe el corpus, los borradores fallan a
propósito. Lo que sí corre en el CI son los tests de `:tools:corpus-authoring`, y entre ellos el
golden que fija qué tiene que encontrar sobre el piloto de dos textos. Se reconsidera al cerrar la
fase 3, apuntando ya a `docs/corpus/aceptados`.

Las capturas se graban en Windows y el CI las compara en Linux: todas usan `LectioScreenshots.options`
(`:core:testing`), con una tolerancia por píxel de 0,15 que ignora el suavizado distinto de cada sistema
(medido: 0,027 como mucho) y detecta una línea de texto movida 1 px. No se sube: un cambio real la supera.

El entorno de Python con OpenCV y NumPy para `timing_check.py` está en `scripts/timing/.venv`
(ignorado por git). Si falta: `py -3.13 -m venv scripts/timing/.venv` y
`scripts/timing/.venv/Scripts/python -m pip install opencv-python numpy`.

El CI (`.github/workflows/ci.yml`) ejecuta `assembleDebug testDebugUnitTest koverVerify
checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`. `checkPresentationTiming` es la guarda de la regla 4
en cada `:engine:*`; va explícita porque el CI no ejecuta `check`.

## Convenciones

- Identificadores en inglés; comentarios y documentación en español.
- Commits: `feat(engine/orp): …`, `fix(data/pdf): …`, `docs: …`
- Una rama por fase: `fase-1-lector`, `fase-2-ingesta`…
- Tests de motor en JVM puro. Nada de emulador en el bucle de desarrollo.
- Los ajustes nuevos van a `UserSettings` (Proto) **y** a `SessionConfigSnapshot`.
- Nada de aleatoriedad sin semilla: todo lo que sortea recibe `Random(seed)` y la semilla se guarda.

## Decisiones fijadas (`docs/10`, 17-09-2026)

- **Proyecto:** Lectio · paquete `app.lectio.trainer` · minSdk 26 · repositorio privado, sin
  licencia mientras lo sea y **GPL-3.0 al publicar** · distribución: APK en GitHub Releases
  durante el desarrollo y Google Play al publicar · v1 = camino corto 0→1→2→3→5.
- **Estructura:** los ~25 módulos de `docs/02` §3 con Hilt · Room · DataStore Proto ·
  Navigation Compose con rutas tipadas · `libs.versions.toml`.
- **Lector:** solo vertical, orientación bloqueada durante el bloque · temporización natural por
  defecto, la constante disponible como condición de control · el bloque se renormaliza siempre y
  se muestra el WPM real · duración mínima de palabra 60 ms y tope de 900 WPM · paso de velocidad
  de 25 WPM · ORP proporcional `p = 0,35`, desactivado al instalar, con letra en color y guías ·
  tema del sistema fuera del lector, oscuro dentro.
- **Medida:** umbrales de comprensión en escala **bruta**; la curva se ajusta sobre la corregida y
  convierte el objetivo (`docs/04` §6.2) · línea base obligatoria antes de entrenar · corpus MVP
  de 12 textos × 2 variantes × 6 preguntas · niveles de una sola palanca, el WPM lo fija el
  adaptativo (`docs/07` §6) · **experimentos B y D** en la v1; C se analiza con las observaciones
  pareadas que dejan las sesiones, sin preregistro; E queda para después.
- **Datos:** Auto Backup más exportación diaria · muestras de timing podadas a los 6 meses · sin
  telemetría, los fallos a un fichero local.

Sin decidir: `docs/10` §168–170; §169 y §170 son personales. Los documentos asumen "medición rigurosa"
y "un resultado negativo es válido". El hueco **H6** se cerró al abrir la fase 2 (`docs/04` §1.1).

## Estado

Fase actual: **4 — grupos y fijaciones, arrancada el 20-09-2026**, en la rama `fase-4-grupos`, que
sale de `fase-3-comprension` porque la fase 3 aún no está fusionada: su PR, el **#6**, sigue abierto
y **A5 —tu revisión de los 168 ítems— sigue pendiente**. Hasta que #6 entre en `main`, esta rama
lleva encima los commits de la fase 3.

La fase 4 **no está en el camino corto** de la v1 (0 → 1 → 2 → 3 → 5, `docs/10` §166d): es una
ampliación, y hacerla ahora retrasa el adaptativo de la fase 5. Se arranca porque tú lo pediste.

Decidido al abrir la fase, las cuatro que bloqueaban: **§47c** (el ancho objetivo de un grupo se
mide en píxeles), **§48b+d** (`msGrupo = a + b·caracteres` por defecto, con `PROPORTIONAL`
disponible y guardada, y **§49b**: `a` = 80 ms de partida, estimarlo de los datos espera a la fase
7), **§50b+d** (un grupo cruza el final de frase penalizado y **nunca** el de párrafo) y **§54d**
(el marcapasos es un modo propio, `CONVENTIONAL_PACED`, y no un ajuste, para que una sesión de
control con marcapasos no se mezcle con una sin él). Se aplican con su recomendación, sin preguntar
(`docs/10` §180c): **§51b**, **§52b** (6 palabras por fijación como tope), **§53b** (3 → 2, y 1 solo
si la comprensión aguanta), **§55b**, **§56b**, **§57b**, **§58c** y **§107d**. **§8** se queda en
**a**: solo vertical también en los modos 4 y 5, contra lo que sugería su `→` para esta fase.

Hechas **A y B**. `:engine:chunking` —vacío desde la fase 0— ya tiene las tres piezas de
`docs/04` §4: el **Chunker** por programación dinámica con el ancho en píxeles, el **ChunkTimer**
con `msGrupo = a + b·caracteres`, y el **LineZoner** con las zonas por renglón de §4.4 y su punto de
fijación. Y la capa de datos: los dos valores nuevos de enum, `FixationLimits` y `GuideLevel` en
`:core:model` con sus topes aplicados en `coherent()`, y la sección 4 de Ajustes con su etiqueta de
P2. El CI pasa entero: 127 suites y 1.151 tests.

Lo que de verdad importa de A2: **el modo 4 y el modo 2 duran lo mismo al mismo WPM nominal** —la
condición del experimento D— y eso no sale de afinar una fórmula, sino de que los dos apunten al
mismo objetivo, `palabras × 60 000 / WPM`, que no depende de cuántos ítems haya. La igualdad tiene
una precondición y el código no finge lo contrario: los dos modos la alcanzan en regiones distintas,
y a 900 WPM con grupos de dos el coste fijo de 80 ms puede no caber. Entonces `fit.exact` es false y
el bloque sale más lento, nunca más rápido (§32c). Lo encontró una revisión adversarial de tres
lentes, no la lectura del código.

Decidido sobre la marcha en A y B, para `docs/09` §11 al cerrar la fase:
- La penalización por cruzar un final de frase es **4,0**, entre la palabra funcional y la
  huérfana: `docs/04` §4.2 no la preveía y el valor es 🟦 una conjetura de esta fase.
- El techo de un grupo es `maxFactor × base × palabras del grupo`, no el de una palabra, o un grupo
  de seis duraría menos que lo que contiene.
- La **`b` no se vuelve negativa** para cuadrar: recortarle tiempo al contenido sería inventarse
  velocidad.
- `charsIn` cuenta lo mismo que `TextMetrics.charCount` —letras y cifras de palabras—, no el tramo
  del original con espacios y signos dentro.
- Con **k = 1 la zona es el renglón entero por construcción**; con k ≥ 2 el número de zonas puede no
  ser exactamente k, porque el coste es un objetivo de ancho y no una cuenta.
- Una **marca de relectura no suma a los retrocesos**: `backtrackCount` significaría dos cosas
  distintas según el modo. Queda en `interaction_event` con su tipo.
- `chunkTimingId` y `chunkingStrategyId` dejan de admitir el centinela `"NONE"` de antes de la fase
  4, y `coherent()` corrige cualquier identificador que no conozca. Lo destapó una captura: la fila
  de Ajustes enseñaba «Proporcional» mientras la sesión congelaba «NONE».
- El coste fijo de aparición **no se expone en Ajustes**, aunque el ajuste exista: §49d dice que se
  estime de los datos a partir de la fase 7.

Hecha **C**, el modo 4 en el lector, en tres commits y con el CI entero en verde. La decisión que
más arrastra: **los grupos viven en `RsvpItems` y `RsvpPlan`**, la misma línea temporal que consume
todo el lector, y no en una propia de `:engine:chunking`. Así `BlockRunner`, el registro del timing,
los tramos y el retomar no tienen dos caminos, y el experimento D compara dos disposiciones y no dos
implementaciones. El `ChunkTimer` de A2 se integró ahí; `:engine:chunking` vuelve a hacer solo la
partición. La disposición sin grupos queda idéntica bit a bit, con un test que lo fija.

Decidido sobre la marcha en C, para `docs/09` §11 junto a los de A y B:
- `wordIndex` de un ítem sin palabras es el del ítem anterior, no «la última palabra que empezó»:
  así la pausa tras un grupo apunta al grupo. Sin grupos es lo mismo de siempre.
- `firstItemOf` y `firstItemOfWord` devuelven el ítem que **contiene** el token o la palabra; la
  búsqueda anterior devolvía -1 para el interior de un grupo y retroceder saltaba al principio.
- `presentation_sample.itemWords` son las palabras que empiezan en el ítem (n en un grupo), e
  `itemChars` de un grupo son sus letras y cifras. `orpIndex` de un grupo es la letra dentro del grupo
  sin sus signos de apertura; con A/B manda la frase de su primer token.
- En `FIXED_PLUS_LINEAR` las pausas conservan su duración y no se escalan; en `PROPORTIONAL` se
  escalan como en el modo 2.
- El máximo de palabras de un grupo es el pedido, así que «3 palabras/fijación» es un tope; el
  objetivo en píxeles es ese número por el ancho medio de una palabra **de ese texto**.
- El ancho máximo de un grupo es el que deja el lado más corto del ancla, con la proporción del ORP
  y con el centro; un test con `TextMeasurer` real comprueba que ningún grupo se relaja.
- La sesión es `CHUNKED` lleve ORP o no.
- El punto tenue del modo 4 sale con guía **2 o más**, como dice `docs/07` §2.2. La tabla de §4.4 es
  del modo 5 y con guía 1 pone un punto: en el modo 4, con guía 1 no hay punto. Es una incoherencia
  del documento que se deja escrita, no se resuelve.
- `G` cicla el nivel **hacia abajo**, que es la dirección del entrenamiento.

Siguiente: **D** (modo 5), **E** (modo 1 entero) y **F** (cierre). D reutiliza la línea temporal:
una zona es un grupo, así que su duración y su registro ya existen.

La fase 3 queda **en revisión**, en la rama `fase-3-comprension` y con el PR #6 abierto. Lo que
sigue:

Fase anterior: **3 — comprensión, arrancada el 20-09-2026**, en la rama `fase-3-comprension`, que sale
de `main` con la fase 2 ya fusionada (PR #5). Su trabajo dominante es el **corpus curado** —doce textos
× dos variantes—, que es el riesgo principal del proyecto (`docs/08` §9) y lo único que no puede
cerrarse sin ti: un ítem que no hayas revisado no es calidad A (`docs/06` §2.4).

Decidido al abrir la fase: **§76b** (la comprensión se corrige por azar por dentro y se muestra la
bruta), **§122d** (`chance_corrected_v1` por defecto, `thresholded_v1` disponible en Ajustes),
**§123** (WPM, comprensión y velocidad efectiva juntos, la efectiva destacada) y que la **línea base
entra parcial en esta fase**, con un modo 1 mínimo y sin los dos ejercicios de §84d, que esperan a la
fase 6.

Hechas **A1 y A2**: el esquema del corpus (`docs/06` §2.2) vive en `:core:model` porque lo leen el
validador y el futuro cargador; y `:tools:corpus-authoring` —el módulo 31— comprueba los ficheros con
veintiuna reglas calibradas sobre el piloto de dos textos, más una hoja de tapado y otra de evidencia
para la revisión humana. De los cinco ítems que el piloto mandaba descartar, la máquina decide uno: el
filtro 1 no se automatiza, y el informe lo dice en cada pasada. El CI pasa entero: 107 suites y 999
tests. Los umbrales están medidos sobre **dos** textos (`docs/01` 🟦): al llegar al cuarto hay que
volver a imprimir las tablas antes de darlos por fijados.

Hecha **A3**: los dos textos del piloto rehechos, en el esquema v1 y por su revisión 2, con cero errores del validador. Un segundo revisor respondió los veintiocho ítems a ciegas y los acertó todos; `docs/corpus/borradores/validacion-r2.md` explica por qué eso **no** es un veredicto sobre los ítems —el filtro 1 mide una propiedad de **este** lector (`docs/06` §2.3)—, qué doce defectos generales dejó (arreglados) y qué siete quedan abiertos para ti.

Hecha **A4**: el corpus del MVP está escrito. **Doce textos y 168 ítems, cero errores del validador**; cinco de divulgación, cinco de narrativa sencilla, un ensayo y una noticia, con el jurídico fuera a propósito. Cuatro están reservados para la línea base (`div-004` y `nar-004` la primera ronda, `div-002` y `nar-005` la segunda): **no se entrena con ellos**.

La capa mecánica converge y está cerrada. La otra no, y es el resultado de la fase: iterar los ítems contra un revisor de máquina **no converge** —cada ronda arregla lo que señaló la anterior y la siguiente señala otra cosa—, que es justo lo que `docs/06` §2.3 decía antes de empezar: el filtro 1 mide una propiedad de **este** lector. `docs/corpus/borradores/validacion-a4.md` lo cuenta con las cifras, y `revisiones/` trae por texto lo que encontró la máquina, para usarlo como pista.

Hecho el resto de la máquina, en seis capas (B–F), con el CI entero en verde tras cada una:

- **`lectio.db` v4 y v5.** Las tres tablas de la comprensión (`docs/03` §2.5) con sus migraciones y
  sus tests, y `text.reservedFor`, que impide que una sesión de entrenamiento gaste las preguntas de
  un texto que la línea base necesita virgen. Los centinelas, explícitos: `"UNKNOWN"` y no `"NONE"`
  aunque se pudiera deducir, porque lo deducido no debe confundirse con lo medido.
- **`:engine:metrics`.** La comprensión en las dos escalas y las tres fórmulas de velocidad efectiva.
  La trampa queda fuera del porcentaje: si contara, un 100 % se leería como un 88 %, y hay un test
  con ese número. `Comprehension.of` devuelve null cuando no hay nada que puntuar, que es «sin
  medir» y no un cero.
- **`:qgen:api`, `:qgen:local`, `:qgen:curated` y el `QuestionResolver`.** Los seis tipos de
  `docs/06` §3.1, la puerta de §3.3 y la regla de oro con un test por cada `Purpose`. La calidad A
  pide firma **y** huella del texto: los doce borradores entran como **B**, sirven para entrenar y
  no para una línea base.
- **`:data:corpus` y las respuestas.** Los doce ficheros viajan en el APK y se cargan al arrancar,
  sin normalizar el cuerpo —los offsets y la huella apuntan a ese texto exacto—, con un segmento por
  texto y de forma idempotente. `persist` no reescribe un conjunto ya respondido.
- **`:feature:comprehension`, el modo 1 y `:feature:stats`.** Responder, corregir con la evidencia
  del texto delante, y los tres números de `docs/10` §123 juntos con la efectiva destacada. El modo 1
  (`docs/07` §2.4) es la condición de control, cronometrada con `nanoTime` y sin marcapasos, que es
  de la fase 4. Las estadísticas no tienen columna de WPM: cada fila lleva su comprensión al lado.
- **Honestidad.** El barrido no encuentra ninguna frase prohibida, y la velocidad efectiva lleva ya
  su etiqueta 🟦 de P2 en los dos sitios donde sale. El barrido P2 pendiente de la fase 1 se cierra
  en falso positivo: ni Ajustes ni el lector prometen un beneficio, describen lo que hace cada
  control.

Seis módulos nuevos —`:qgen:api`, `:qgen:local`, `:qgen:curated`, `:data:corpus`,
`:feature:comprehension` y `:feature:stats`—, 37 en total. El CI pasa entero: 124 suites y 1.121
tests, y el manifiesto fusionado sigue sin declarar `INTERNET` (regla 7, comprobada a mano).

Siguiente: **A5, tu revisión de los 168 ítems**, que es lo único que convierte esto en calidad A y lo
único que no puede hacer nadie más. Empieza por los cuatro de la línea base, que no admiten una
segunda oportunidad.

**Hasta que A5 esté hecha, la línea base no puede completarse**, y por eso el entrenamiento **no**
está bloqueado aunque `docs/10` §83b pida que lo esté: `findUnused` solo admite calidad A, todo lo
empaquetado es B, y bloquear hoy dejaría la app inservible. Se cierra copiando los ficheros a
`docs/corpus/aceptados` con su `reviewedBy` y su `textSha256`; entonces cada conjunto sube a A solo,
sin tocar código. Lo que eso arrastra —la orquestación de las dos rondas de §85b, entre otras cosas—
está en `docs/09` §10.

Decidido sobre la marcha en las capas B–F: catorce huecos, G48–G61 en `docs/09` §10. Los tres que
más arrastran: la calidad A pide firma y huella (G49), el suelo de cuatro ítems para declarar «sin
medir» (G51) y que las medias de las estadísticas dejen fuera las sesiones excluidas del análisis
(G57), que lo enseñó una captura y no la lectura del código.

La fase 2 se cerró el 20-09-2026 y está fusionada en `main` con el PR #5; la rama `fase-2-ingesta` se
conserva. De su criterio de aceptación están comprobados los fixtures de `docs/05` §7 contra sus
`.expected.txt` y el CI entero en verde; **queda que leas un PDF tuyo en tu móvil**, que es lo que
puede mandar a recalibrar la calidad de extracción y el troceo: hasta ahora se ha medido todo con
prosa generada.

Qué dejó la fase 2 (el detalle, en `docs/08` §8, y las decisiones sobre la marcha, en `docs/09` §9):
cuatro módulos nuevos —`:engine:ingest` con el modelo intermedio, los nueve limpiadores, la
composición, el troceo y la calidad; `:data:ingest-pdf`; `:data:ingest-text`; `:feature:library`—,
30 en total; la cadena de `docs/05` entera detrás de puertos; las pantallas de importar con su
revisión, la biblioteca, la ficha de cada texto, el inicio rehecho, el lector leyendo trozos y la
sección de trozos en Ajustes; compartir texto o ficheros con Lectio (§67b); `lectio.db` v2 y v3 con
sus migraciones y sus tests; H6 cerrado y la lista de frecuencias en 50.000 formas. El CI pasa
entero: 97 suites y 907 tests. El APK de depuración son 17,5 MB, con PdfBox y sin BouncyCastle, que
se excluye porque los tres cifrados de contraseña se descifran sin él y hay un test de cada uno.

Comprobado en el emulador sobre datos reales, no solo en tests: la migración v1 → v2 → v3 sin perder
nada, importar un PDF de 8 páginas con su revisión (7 encabezados y 8 números de página fuera, 46
palabras cortadas unidas, 159 saltos de línea unidos, una unión dudosa confirmada a mano), leerlo por
trozos y el resumen con su «sin medir».

Abierto al cerrar, por orden de urgencia:
- **Tu parte:** leer un PDF propio en tu móvil (el criterio que falta) y responder `docs/10` §168–170.
- P2 llega solo a las tres cifras de la fase 2 (dificultad, calidad de extracción y género propuesto)
  y al INFLESZ: falta el barrido por los textos explicativos de la fase 1 (Ajustes y lector).
- `session.textDifficultyScore` se congela sin identificador de fórmula, mientras `text` sí lo guarda
  (`difficultyFormulaId`): decidir si la sesión lo guarda también, antes de que las sesiones cuenten.
- La ventana de 30 minutos para retomar sigue contando desde `startedAt`, no desde la última lectura.
  Con trozos de 400–600 palabras el caso es más raro, pero la decisión sigue pendiente.
- De `docs/07`, sin implementar: §39d (pulsación larga de ← para retroceder un párrafo), §107d (abrir
  el panel también al pausar) y el aviso de TalkBack de §10.
- `displayRefreshHz` se lee después de pedir el modo de más refresco.
- `MIN_STEM = 3` se queda como está: cambiarlo movería la dificultad ya guardada de los textos.
- Los umbrales de la calidad de extracción, del troceo y de la heurística de género son conjeturas
  calibradas con prosa generada (`docs/01` 🟦): el primer PDF real puede obligar a recalibrarlos.
- Fase 5: bloques con distinta configuración o texto dentro de una sesión (`docs/07` §7.1); la consulta
  de la curva de §6 filtra por `timingValid` y no por `excludedFromAnalysis`.
- Fase 8: el esbozo de `ExperimentRunner` en `docs/08` §3.1 usa `SplitMix64Random`, que vive en
  `:engine:orp`; es una propuesta, no una decisión.

La fase 1 se cerró el 19-09-2026 y está fusionada en `main` con el PR #4; la rama `fase-1-lector` se
conserva. Qué dejó la fase 1: los cinco motores (`tokenizer`, `rsvp`, `orp`, `scheduling`, `difficulty`, con
Kover ≥ 98 %), `:core:model`, `:core:datastore`, `:core:database` (v1 sin publicar: `lectio.db` y
`timing.db`), `:domain`, `:data:library`, `:data:sessions`, `:tracking:api` y las pantallas `home`,
`import` (pegar texto), `reader` (RSVP con ORP, panel, resumen, retomar, bloque de calibración) y
`settings`. Atkinson Hyperlegible Next y Mono empaquetadas y la lista de frecuencias de P7, con sus
licencias en `THIRD_PARTY.md`. `scripts/timing/timing_check.py` para analizar el registro y una
grabación. El CI pasa entero con `verifyRoborazziDebug`: 33 suites y 192 tests.

Todas las decisiones de la fase están en `docs/`. El índice de los huecos G1–G25, con dónde quedó
escrito cada uno, está en `docs/09` §8. Además:
- **P7**: FrequencyWords 2018, 5.000 formas (`docs/04` §5.2).
- **Muestras de timing** en `timing.db`, fuera del respaldo en la nube (`docs/03` §2.10 y §5.1).
- **Fuente**: Atkinson Hyperlegible Next en toda la app (`docs/07` §1.2).
- **Verificación de timing**: la interna, en el móvil del usuario, sin cámara lenta por decisión suya
  del 19-09-2026 (`docs/08` §7, `docs/timing-verification.md`). Sin cámara no se mide la latencia
  variable entre el reloj de fotogramas y la pantalla, y los valores de ese día no se registraron.

Lo que la fase 1 dejó abierto y la fase 2 cerró: la unidad de `session.charsPresented` (ahora cuenta
letras y cifras, como `TextMetrics.charCount`), la poda de las muestras de timing (la llama
`LectioApplication` al arrancar, `docs/10` §29b), las 5.000 formas para unir palabras cortadas (ahora
50.000) y el hueco H6.

La fase 0 se cerró el 18-09-2026 y está fusionada en `main` con un commit de merge; la rama
`fase-0-esqueleto` se conserva. Plan en `docs/08` §8.

Qué dejó la fase 0: 19 módulos (`app`, los ocho `core/*`, `domain` y los nueve `engine/*`; `data/*`,
`qgen/*`, `feature/*`, `tracking/*` y `tools/*` nacen en su fase) con sus convention plugins, tema
base, cadenas ES/EN, navegación vacía con rutas tipadas, README, CHANGELOG (`scripts/changelog.sh`,
al cerrar cada fase) y CI en verde en github.com/PeioOrbe/lectio (privado). El APK arranca en el
emulador (API 36) en los dos idiomas.

Guardas del build, todas probadas en negativo: `engine`, `domain` y `core:model` sin Android; ningún
motor depende de persistencia ni de interfaz, ninguna pantalla de otra; `checkPresentationTiming`
(regla 4) en cada `:engine:*`; Kover al 85 % en `:engine:*` (§154b); `ForbiddenClaimsTest` con las
ocho frases de `docs/00` §4 en español e inglés; mismas claves en los dos idiomas. El hook
`check-claims.sh` solo lleva patrones en español: el juez es el test. La regla 7 (sin `INTERNET`)
se comprueba a mano sobre el manifiesto fusionado; no hay guarda automática.

Decidido el 18-09-2026, tras el cierre: **un ancla ORP por tema**, ajustada a su fondo (todas
≥ 4,5:1; un color único no pasa de ~3,8:1), y `SessionConfigSnapshot` congela también
`anchorColorArgb` y `guideColorArgb` (`docs/07` §1.1, `docs/03` §2.3). `ReaderColorsTest` vigila
los contrastes. La fase 1 crea el snapshot con esos dos campos desde la primera versión.

Sobre `targetSdk`: desde la 36, Android ignora la orientación fija en pantallas de 600 dp o más
(§9a en tablets y plegables). Con 36 aún se puede excluir la app con
`android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`; con 37 esa exclusión desaparece
(comprobado en developer.android.com el 18-09-2026). Por eso se queda en 36.

Entorno: AGP 9.4.0, que trae Kotlin incorporado —no se aplica `org.jetbrains.kotlin.android`—,
Kotlin 2.4.20, KSP 2.3.12. Android Studio Quail 4 (2026.1.4) o posterior; Panda 3 solo admite AGP
hasta la 9.1. Roborazzi irá en todos los `:feature:*` (§156b) y `verifyRoborazziDebug` entra en el
CI con el primero. `ForbiddenClaimsTest` lleva más patrones que los cinco de `docs/08` §6.2, que
dejaban pasar cinco de las ocho frases de `docs/00` §4. El árbol de `docs/02` §3 tiene 46 módulos,
no los "~25" de `docs/10` §15a.
Decisión sin responder (`docs/10` §180c): si es 🔴 o 🟠, o su recomendación es compuesta o no
existe, **pregunta antes de implementar**; si no, aplica la recomendación `→` y dilo.
