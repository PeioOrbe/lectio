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
| `docs/09` | Dos revisiones: errores corregidos y huecos abiertos H1–H13 (la segunda en §7) |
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
```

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

Sin decidir: el hueco **H6** (`SpanishSyllables.isPlausible`, fase 2) y `docs/10` §169–170, que son
personales. Los documentos asumen "medición rigurosa" y "un resultado negativo es válido".

## Estado

Fase actual: **1 — lector, en curso** en la rama `fase-1-lector` (abierta el 18-09-2026). Tareas
aprobadas el 18-09-2026 con las recomendaciones de la propuesta: fuente Atkinson Hyperlegible Next
(la Mono como condición de §110b), `targetSdk` 36 con la exclusión de orientación, 34 sp fijo y
partición silábica (§111 → b, §44b), cifras centradas con `numberExtraMillis` (§46, 50 ms, conjetura),
§99d, sin sonidos (§102a). Huecos resueltos por propuesta, a pasar a `docs/` al cerrar:
- G1: la línea temporal se reconstruye en cada salto (tramos); cambiar el WPM abre bloque nuevo;
  `wordsPresented` cuenta palabras distintas.
- G2: en modo natural la pausa de fin de frase o párrafo es un ítem propio con punto de fijación
  (§37c) y raya de párrafo (§36b); coma y punto y coma alargan la palabra.
- G3: `SpanishSyllables` también parte en sílabas; la duración se reparte por caracteres.
- G4: el snapshot añade la estrategia configurable, el par A/B (alterna por frase), `lexiconId` y
  el tema del lector. G5: columna `powerSaveActive`. G6: texto pegado como `TextEntity(PASTED)` con
  `:engine:difficulty` y género elegido al pegar. G7: `profileId = "local"`. G8: modo de pantalla
  fijado durante el bloque.
- **Sin decidir, P7**: lista de frecuencias para `isRare` (licencia de SUBTLEX-ESP sin comprobar).
  Hasta entonces `NoLexicon`, `lexiconId = "NONE"`.
- De la revisión de `engine/tokenizer` (`revisor-motor`, 18-09), también a `docs/` al cerrar:
  G9, fin de frase: ningún signo cierra si sigue minúscula; el punto no cierra tras abreviatura de
  la lista, símbolo de dos partes (`a. C.`, `EE. UU.`) o inicial de nombre; la raya pegada separa
  palabras. G10, sílabas según la RAE: la h intercalada no rompe el diptongo (`prohi-bir`) y dos
  débiles son diptongo aunque lleven tilde (`cuí-da-te`); el esbozo de `docs/04` §1.1 fallaba en
  ambas. G11: `?`, `!` o `…` que no cierran frase pausan como coma. Límite de G2: a más de ~850 WPM
  un texto de frases muy cortas no tiene renormalización exacta (todo al suelo de 60 ms) y se
  muestra el WPM que resulta (§32c).

- De la segunda revisión (`rsvp`, `orp`, `scheduling`, `difficulty`), corregido: p95 por rango más
  cercano; `TimingProperties` y demás ya no se comparan consigo mismas (usan el recuento del
  generador); `TimingRecorder` por índice del texto, sin duraciones negativas tras retroceder, sin
  el primer ítem de cada tramo en las estadísticas y sin asignar en el fotograma; las cifras fuera
  de INFLESZ (G14); sufijos de abstracción en plural. El tope de G2 es `1000·L/(L+1)` WPM con L
  palabras por frase (500 en diálogo de una palabra, 857 con 6), no ~850: a pasar a `docs/`.
- G12: cambiar en el panel un ajuste que congela el snapshot (ORP, temporización, fuente, tema…)
  cierra la sesión y abre otra en el mismo punto; cambiar el WPM solo abre bloque (G1).
  G13: `session_block` guarda `startWordIndex`/`endWordIndex` (qué pasaje, y retomar §103d).
- Defectos de la especificación, sin tocar: la subordinación de `docs/04` §5.2 casi no pesa (solo
  cinco conectores frente a un máximo de 6 por cada 100 palabras); WPM por defecto sin especificar
  (250 provisional).

Hecho en la fase 1, en commits de `fase-1-lector` (18-09-2026): los cinco motores (`tokenizer`,
`rsvp`, `orp`, `scheduling`, `difficulty`) con Kover ≥ 98 %; `:core:model`, `:core:datastore` (Proto
con campos `optional`), `:core:database` v1 con `block_segment` y `MigrationTest`; `:domain`
(puertos, `SessionLifecycle`, `RecordBlock`, `ResumeProgress`, `ImportPastedText`); `:data:library`
(textos en ficheros) y `:data:sessions` (Room); `:tracking:api`; `:feature:home`, `:feature:import`
(pegar texto), `:feature:reader` (RSVP con ORP, panel, resumen, retomar) y `:feature:settings`; Hilt y
navegación cableados en `app`. El conjunto del CI pasa entero con `verifyRoborazziDebug` (27 suites,
162 tests). `TimingProperties` probada con mutación. `MigrationTestHelper` va con
`AndroidSQLiteDriver`: el de `SupportSQLiteDriver` falla en Windows. Quedan: revisión adversarial
del lector y del modelo de datos, `auditor-datos`, bloque de calibración y
`docs/timing-verification.md`, `/timing` en móvil real, la fuente Atkinson, y pasar G1–G14 y las
correcciones a `docs/` al cerrar.

Correcciones al plan (18-09-2026, tras revisarlo; van a `docs/` al cerrar, junto con G1–G8):
- **G1 revisado.** El bloque sigue siendo la unidad del plan (`docs/02` §2.2, `docs/07` §7.1) y
  cambiar el WPM **no** abre otro bloque: abre un *tramo* dentro de él. Entidad `block_segment`
  (bloque, orden, `nominalWpm`, ítem inicial, `activeMillis`, error medio y jitter); muestras y
  eventos llevan `segmentIndex` y sus instantes son relativos al tramo; el bloque agrega el jitter
  de sus tramos. `speedAdjustCount` y `SPEED_UP/DOWN` quedan como en `docs/03`.
- **G4 incluye `numberExtraMillis`** (regla 6): snapshot, Proto `NaturalTiming`, `docs/03` y `docs/04`.
- **Dificultad sin léxico.** Con `NoLexicon`, `TextEntity.rareWordRatio` es nulo y `difficultyScore`
  usa los pesos renormalizados sin ese término; `TextEntity` guarda también `lexiconId`. Sobre P7:
  FrequencyWords (CC BY-SA 4.0) es compatible con GPLv3 de forma oficial desde 2015; SUBTLEX-ESP se
  distribuye solo para investigación. Cerrar P7 antes de la fase 3, cuando las sesiones cuentan.
- **A/B de ORP reproducible.** La estrategia de cada frase sale del **índice de frase** y de
  `orpAbSeed`, no del orden de presentación, que un retroceso cambia; cada `presentation_sample`
  guarda `orpStrategyId`.
- **Modo constante.** Sin pausa de frase; la pausa de párrafo existe como ítem de **una** duración
  base, con su raya (§36b), para que constante y natural se distingan por la modulación y no por la
  señal de párrafo. `pauseMillis` cambia en consecuencia.
- **Reanudar tras un toque:** punto de fijación de 1 s (§38c). El 3·2·1 solo al empezar, al cerrar
  el panel y al volver de segundo plano.
- La tarea 10 incluye `Home` con sus entradas: pegar texto, ajustes y retomar la sesión (§103d).
- Sesiones de la fase 1: `plannedBy = FREE`, `levelId = null` (§168); no cuentan para niveles ni series.
- §111 se lee "34 sp **sin reducción automática**": el tamaño sigue siendo ajustable (`docs/07` §9, sección 5).
- Pendiente de ti: qué móvil graba a 240 fps para `/timing`; comprobar la OFL de Atkinson Hyperlegible
  Next al descargarla (la descarga necesita tu visto bueno; hasta entonces `FontFamilyId.SYSTEM`).
- **Aplicado el 18-09-2026**, todo lo de esta lista: segmentos (`block_segment`, `TimingRecorder` por
  segmento), `orpStrategyId` por muestra, modo constante con pausa de párrafo de una base y sin pausa
  de frase, dificultad sin léxico (`rareWordRatio` nulo, pesos renormalizados, `lexiconId` en el
  texto), fijación de 1 s al reanudar (`Phase.FIXATION`), `Home` con retomar, `plannedBy = FREE`.
- **Partir por sílaba se decide con la palabra anclada** (18-09-2026): docs/10 §44b descartó
  desplazar el ancla (su opción c), así que una palabra que cabe en pantalla pero no con su letra
  ancla sobre el ancla se parte, y cada trozo se ancla por su propia letra; el ancla solo se relaja
  si ni el trozo más corto cabe (la fila «se relaja» de `docs/04` §3.2 queda para ese caso). Con
  los valores por defecto (34 sp, margen 24 dp, ancla al 42 %) en 411 dp, «extraordinariamente» se
  parte en «extraordinariamen-» / «-te»; `AnchorStabilityTest` lo fija. A `docs/04` §3.2 al cerrar.
- Cada `:feature:*` lleva una captura de Roborazzi en `src/test/screenshots/` (la de `reader` es el
  test de anclaje de `docs/04` §3.3). Un módulo de pantalla sin ningún test hace fallar
  `testDebugUnitTest` (Gradle 9). `ui-test-manifest` va en `debugImplementation` del plugin de
  feature para que `createComposeRule` arranque bajo Robolectric.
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
dejaban pasar cinco de las ocho frases de `docs/00` §4. El árbol de `docs/02` §3 tiene 44 módulos,
no los "~25" de `docs/10` §15a.
Decisión sin responder (`docs/10` §180c): si es 🔴 o 🟠, o su recomendación es compuesta o no
existe, **pregunta antes de implementar**; si no, aplica la recomendación `→` y dilo.
