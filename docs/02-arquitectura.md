# 02 — Arquitectura, stack y estructura de carpetas

---

## 1. Stack

### 1.1 Base

| Componente | Elección | Nota |
|---|---|---|
| Lenguaje | **Kotlin 2.x** | K2. Motores en Kotlin puro (`kotlin("jvm")`), sin dependencias de Android → tests en JVM, en milisegundos, sin emulador |
| UI | **Jetpack Compose + Material 3** | `withFrameNanos`, `TextMeasurer`, `drawWithCache` |
| minSdk | **26** (Android 8.0) | `java.time`, fuentes descargables, `PdfRenderer` estable |
| targetSdk / compileSdk | **targetSdk 36**; compileSdk, la API estable más reciente (37) | Desde la 36, Android ignora la orientación fija en pantallas de 600 dp o más; con 36 la app aún puede excluirse (`PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY`, en el manifiesto) y con 37 no. Por eso se queda en 36 (decidido el 18-09-2026). Compilar contra la 37 lo piden las AndroidX del catálogo y no cambia el comportamiento en ejecución |
| Build | **Gradle KTS + version catalogs** (`libs.versions.toml`) + **convention plugins** en `build-logic/` | Con 46 módulos en el árbol (§3), de los que existen 40, los convention plugins dejan de ser lujo. En la fase 1: AGP 9.4, Kotlin 2.4.20 y KSP 2.3.12. AGP 9 trae Kotlin incorporado, así que en los módulos de Android no se aplica `org.jetbrains.kotlin.android`; hace falta Android Studio Quail 4 (2026.1.4) o posterior |
| KSP | Room, Hilt | Nada de KAPT |
| DI | **Hilt** | Alternativa razonable: Koin, más simple, menos verificación en compilación |
| Asincronía | **Coroutines + Flow** | `StateFlow` para estado de UI, `Channel` para eventos de una sola entrega |
| Serialización | **kotlinx.serialization** | Corpus JSON, exportación, snapshots de configuración |
| Fechas | **`java.time`** (`Instant`, `Clock`, `Duration`) | Está en la plataforma desde la API 26 (minSdk), sin *desugaring*. El reloj de pared se inyecta como `java.time.Clock`: fecha las filas y decide la ventana de 30 minutos para retomar; la presentación no lo usa (regla 4). `kotlinx-datetime` sigue en el catálogo, pero ningún módulo lo usa (fase 1) |

### 1.2 Persistencia

| Qué | Con qué |
|---|---|
| Sesiones, textos, preguntas, respuestas, métricas | **Room** (con KSP y esquemas exportados para tests de migración), en `lectio.db` |
| Muestras de timing (`presentation_sample`) | **Room**, en una base propia, `timing.db` (`TimingDatabase`): Auto Backup excluye ficheros, no tablas, y así las muestras quedan fuera del respaldo en la nube (doc. 03 §5.1). Desde Android 12 sí viajan en la transferencia entre dispositivos; en Android 8–11 manda `backup_rules.xml`, donde una exclusión vale para las dos. Cada muestra lleva `recordedAt`, para podarlas sin cruzar bases. El bloque se escribe primero en `lectio.db` y sus muestras después: si la app muere entre las dos escrituras, queda un bloque sin muestras, nunca muestras sin bloque (modelo de datos v1, fase 1) |
| Ajustes de usuario | **DataStore Proto** (tipado; `Preferences` se queda corto con 30+ ajustes) |
| Clave de API del usuario (opcional) | Cifrada con una clave AES no exportable del **Android Keystore** y guardada en DataStore. No se usa `EncryptedSharedPreferences`: toda `androidx.security:security-crypto` está obsoleta desde la 1.1.0 (julio de 2025), y Google remite al Keystore directamente |
| Textos importados grandes | Ficheros en `filesDir`, indexados en Room (no BLOBs en SQLite) |
| Corpus curado | Recurso `assets/corpus/*.json`, cargado a Room en la primera ejecución |

### 1.3 Bibliotecas externas (todas con licencia permisiva)

| Necesidad | Biblioteca | Licencia | Comentario |
|---|---|---|---|
| Extracción de texto de PDF | **PdfBox-Android** (`com.tom-roush:pdfbox-android`) | Apache-2.0 | Port de Apache PDFBox 2.0.x. Mantenimiento lento pero vivo (2.0.27.0). Es la opción realista para extraer texto **con coordenadas** en Android, que es lo que hace falta para detectar encabezados y pies |
| Miniaturas de páginas PDF | `android.graphics.pdf.PdfRenderer` | AOSP | Ya está en el sistema. No extrae texto, solo rasteriza |
| Alternativa a PdfBox | **ComposePdf** (pdfium + Compose Multiplatform) | Verificar | Más moderna; evaluar si PdfBox da problemas de tamaño o rendimiento |
| Gráficos | **Vico** (`com.patrykandpatrick.vico`) | Apache-2.0 | Compose-first, extensible, activa. Necesitaremos un `Marker` y un tipo de capa a medida para el gráfico WPM×comprensión |
| Markdown → texto | **commonmark-java** (`org.commonmark:commonmark` 0.30.0) con las extensiones `ext-gfm-tables` y `ext-yaml-front-matter` | BSD-2-Clause | Fase 2. Recorre el árbol del documento en lugar de adivinar con expresiones regulares: los títulos salen como títulos y el bloque de código no se confunde con prosa (doc. 05 §2.3). Las dos extensiones están porque las dos cosas aparecen en un `.md` de verdad, la tabla y el *frontmatter* |
| EPUB | **Parser propio mínimo** (ZIP + `XmlPullParser` + Jsoup) | — | Un EPUB es un ZIP con XHTML. Solo necesitamos texto plano y capítulos: la superficie de Readium (toolkit completo de lectura) es desproporcionada. Readium queda como plan B |
| HTML → texto | **Jsoup** | MIT | Para limpiar el XHTML del EPUB. No entra hasta la **fase 9**: el Markdown lo lee commonmark-java sin pasar por HTML, así que la fase 2 no la necesita |
| LLM en dispositivo (opcional) | **MediaPipe `tasks-genai`** | Apache-2.0 | En módulo de entrega diferida. Ver doc. 06 §5 |
| Tests | JUnit5, **Kotest** (incluida `kotest-property`), **Turbine**, **Robolectric**, **Roborazzi** | | |

**PdfBox-Android sin BouncyCastle** (fase 2). La dependencia se declara excluyendo el grupo `org.bouncycastle`, que son 10,6 MB de los que el APK se libra: `bcprov` 8,9, `bcpkix` 1,0 y `bcutil` 0,7. PdfBox lo usa para el cifrado de clave pública y para las firmas digitales, y aquí no se lee ninguna de las dos cosas. Los tres cifrados de contraseña que se encuentran en la práctica —RC4 de 128 bits, AES de 128 y AES de 256— se descifran con el `javax.crypto` y el `java.security` de la plataforma, y eso es lo que permite quitarlo: hay un test con un PDF de cada uno de los tres que falla si alguna vez deja de ser verdad (doc. 05 §2.1).

**Material de terceros que no es biblioteca** (fase 1): las fuentes Atkinson Hyperlegible Next y Mono (SIL OFL 1.1) y la lista de frecuencias del español de FrequencyWords 2018, recortada a 5.000 formas. La lista no tiene licencia permisiva sino CC BY-SA 4.0: se distribuye con la misma licencia, que es compatible con la GPL-3.0 de la publicación. Autoría, licencias y origen, en `THIRD_PARTY.md`.

**Lo que NO se añade:** ninguna biblioteca de analítica, *crash reporting* en la nube, publicidad ni red salvo la del generador remoto opcional. Los fallos se escriben en un fichero local que el usuario puede leer y adjuntar si quiere (doc. 10 §30a+b); no se envían a ninguna parte. El `AndroidManifest` de la app base **no declara `INTERNET`**; el permiso vive solo en el módulo opcional `:qgen:remote`.

---

## 2. Arquitectura general

Arquitectura por capas, unidireccional, con una separación que aquí no es ceremonia sino necesidad: **los motores no pueden depender de Android**, porque hay que poder ejecutarlos miles de veces en tests y en simulaciones del algoritmo adaptativo.

```
┌──────────────────────────────────────────────────────────────┐
│  FEATURE  (Compose + ViewModel)                              │
│  reader · drills · import · comprehension · stats ·          │
│  settings · experiments · home                               │
└───────────────────────────┬──────────────────────────────────┘
                            │  UiState (StateFlow) ↓   Intent ↑
┌───────────────────────────┴──────────────────────────────────┐
│  DOMAIN  (Kotlin puro)                                       │
│  casos de uso · modelos · puertos (interfaces de repositorio)│
└───────────────────────────┬──────────────────────────────────┘
        ┌───────────────────┴───────────────────┐
        │                                       │
┌───────┴────────────────┐          ┌───────────┴──────────────┐
│  ENGINE (Kotlin puro)  │          │  DATA                    │
│  rsvp · orp · chunking │          │  room · datastore ·      │
│  adaptive · difficulty │          │  pdf · epub · corpus ·   │
│  metrics · scheduling  │          │  qgen · export           │
└────────────────────────┘          └──────────────────────────┘
```

**Regla dura:** `:engine:*` y `:domain` compilan con `kotlin("jvm")`. Si alguien mete un `import android.*` ahí, el build falla. No es una convención de equipo, es el tipo de plugin de Gradle.

### 2.1 Por qué los motores son puros

Tres razones muy concretas:

1. **Tests rápidos.** `ChunkingEngineTest` con 500 casos generados por propiedades tarda ~2 s en JVM y ~90 s en un emulador.
2. **Simulación del adaptativo.** El algoritmo del doc. 04 §6 necesita validarse contra usuarios sintéticos: 10.000 sesiones simuladas con distintos perfiles para comprobar que converge y no oscila. Eso es un `main()` en JVM, no una app.
3. **Reutilización.** Si algún día hay versión de escritorio o web, los motores viajan enteros.

### 2.2 Flujo de una sesión

```
HomeScreen
   │  elegir texto + modo + nivel
   ▼
SessionPlanner ── construye ──► SessionPlan(bloques[])
   │                             cada bloque: tipo, wpm objetivo,
   │                             config de presentación, duración
   ▼
ReaderScreen ──► PresentationScheduler (withFrameNanos)
   │                 │
   │                 ├─ RsvpEngine / ChunkingEngine → siguiente ítem
   │                 ├─ OrpResolver → índice ancla + desplazamiento en px
   │                 └─ TimingRecorder → onset real (ns), duración real
   ▼
ComprehensionScreen ──► QuestionGenerator (4 implementaciones)
   ▼
FatigueScreen (4 escalas 0–10)
   ▼
SessionSummary ──► AdaptiveController.update(...)
   │                    └─ escribe AdaptiveState del bucket (modo × género)
   ▼
StatsScreen / Dashboard
```

Ese dibujo es el de **una lectura de un texto** (`planKind = READING`: la libre, el modo 1, el texto continuo en
columnas), y en la fase 1 el flujo llegaba solo hasta el resumen del lector: sesión libre (`plannedBy = FREE`), sin
planificador ni preguntas. Una sesión **con plan** —la completa, la corta, la línea base— no se hace en una pantalla
sino en varias, una por paso, y su flujo es el de abajo.

**Cómo quedó en la fase 5** (doc. 09 §12; **histórico**, la fase 6 lo sustituyó: ver abajo). `Train` pide el plan a `PlanProgramSession` —el nivel vigente, el texto que pide y el modo— y `SuggestedStart` le da el WPM de partida y el papel (normal o sondeo) desde el estado del bucket. La sesión del programa **era un solo bloque** en el modo 5, que al terminar iba derecho al cuestionario; la de varios bloques de doc. 07 §7.1 llegó en la fase 6 y esa sesión de un bloque desapareció (doc. 09 G131 y G176–G184). Después: `Comprehension` → `Fatigue` → `Adjustment`, cada una sustituyendo a la anterior en la pila. El resumen no llama al controlador directamente: llama a `ApplyPendingOutcomes.upTo(sessionId)`, que aplica **en orden** las sesiones cerradas que todavía no tienen ajuste y después la propia, y cada una pasa por `ApplySessionOutcome`, que es idempotente y escribe el ajuste y el estado en una transacción.

**Cómo quedó en la fase 6.** «Entrenar» ofrece la sesión **completa** (once pasos, ~27 min) y la **corta** (cuatro,
~8 min), y el perfil ofrece la **línea base** (seis); las tres son sesiones con plan y las tres van por el mismo
**anfitrión**, que pregunta al dominio qué paso toca y navega a él (doc. 07 §7, y la pila en §4):

```
Train  (o Profile → línea base, o Home → retomar)
   │  PlanTrainingSession / PlanBaselineSession → TrainingPlan (datos, sin escribir nada)
   │  «Empezar»
   ▼  StartTrainingSession ── escribe la sesión y TODOS sus pasos (PENDING), en una transacción
TrainingSession (anfitrión)  ◄──────────────────────────────┐
   │  NextStep(sessionId) → el primer paso PENDING          │  StepDone: marca el paso
   ▼  StepRoutes: qué pantalla es, por el paso              │  popUpTo<TrainingSession> { inclusive }
 Warmup │ Reader │ Conventional │ DrillRun │ Comprehension ─┘
   │        └ cada paso lee del paso su texto, su trozo, su modo, su WPM y su snapshot
   │          y al terminar NO cierra la sesión
   ▼  sin pasos pendientes: FinishTrainingSession
Fatigue → Adjustment ──► ApplyPendingOutcomes.upTo(sessionId)
                              └─ un ajuste por bucket que la sesión tocó, todo en una transacción
```

Lo que cambia respecto al dibujo de arriba es el bucle del medio: el plan no es una lista que una pantalla recorra,
sino filas de `session_step` que el anfitrión va consumiendo. Por eso la sesión sobrevive a que el sistema mate la
app —el estado está en la base, no en un ViewModel— y por eso retomarla es ir al anfitrión y dejar que pregunte otra
vez. La fila de la sesión va en el modo `ADAPTIVE` y **no nombra texto ni trozo**: los nombran sus pasos (doc. 07
§7.1). El cierre y el barrido no cambian: siguen siendo `ApplySessionOutcome` y `ApplyPendingOutcomes`, con un ajuste
por bucket en vez de uno solo (doc. 04 §6.6).

Hay una **segunda vía** por la que una sesión llega al adaptativo: el barrido de pendientes, para las sesiones cuyo resumen no se vio —se salió de la fatiga sin guardar, se abandonó el cuestionario, o son de antes de la v6—. Corre en sitios donde ningún cierre puede estar a medias: al pasar el inicio a primer plano (`ON_RESUME`), al pasar «Entrenar» a primer plano —pide la sugerencia para pintar el plan, y `SuggestedStart` barre antes de sugerir—, y al abrir una lectura (el lector y el marcapasos del modo 1, que también piden la sugerencia). **Nunca en la vista previa del atrás predictivo**, que compone la pantalla de debajo en `STARTED` sin pasar a `RESUMED`: con un cuestionario restaurado encima, barrer ahí aplicaba su sesión sin la comprensión. Cualquier llamador nuevo de `SuggestedStart` barre con él y tiene que cumplir la misma condición. `ApplyPendingOutcomes` es único en el proceso (`@Singleton`) y lleva un cerrojo: el cierre de una sesión es idempotente entre llamadas, no entre dos que se solapan. **No corre al arrancar la app**, y es a propósito: el lector cierra la sesión antes del cuestionario, el cuestionario y la fatiga se restauran tras una muerte del proceso, y un barrido en el arranque aplicaba esa sesión sin la comprensión o la fatiga que se guardaban un momento después, para siempre, porque lo aplicado no se rehace. Por la misma razón el cierre corre sin cancelación: el ajuste y el perfil son dos escrituras.

El bloque es la unidad del plan. Cambiar el WPM no abre otro bloque: abre un **segmento** dentro de él (G1 revisado, fase 1; §2.3). Los objetos de motor del bloque en curso —plan, planificador del tramo, `TimingRecorder` y `PresentationClock`— viven en `BlockRunner`, un objeto plano de `:feature:reader` que el bucle de fotograma lee y escribe sin recomponer. El bucle no es del lector: desde la fase 6 vive en `:core:ui` (`rememberShownItem`, §2.3) y solo ve el `PresentationClock` del runner, para que los ensayos de `:feature:drills` presenten con el mismo.

**Punto de guardado** (G17, fase 1). Pasar a segundo plano cierra el bloque en curso y lo guarda con la sesión abierta; en cuanto se ha guardado, queda preparado otro bloque en el mismo ítem y a la misma velocidad. Si se estaba presentando, en la cuenta atrás o en el punto de fijación, la lectura se pausa y al volver hay un 3·2·1, para que no arranque de golpe; si ya estaba en pausa o con el panel abierto, sigue así. Así la sesión se puede retomar aunque el sistema mate la app (doc. 10 §103d y §104b). Solo se guarda un bloque que llegó a mostrar algo, y nunca dos veces (`BlockRunner.closed`; mientras se guarda, el lector no atiende órdenes). El bloque de calibración (§2.3) no tiene sesión y no guarda nada.

**Cómo está partido el lector** (fase 6). Desde la fase 6 una sesión puede tener varios pasos, cada uno con su texto y su configuración (doc. 07 §7.1), y el lector tiene que poder leer uno de ellos dentro de una sesión ya abierta. Para eso el `ReaderViewModel` —861 líneas, sin tests— se fijó primero con un arnés y después se partió en tres piezas, sin cambiar lo que hace:

- **`ReadingPass`**, la pasada por el texto: los intents que mueven la presentación (cuenta atrás, pausas, velocidad, saltos, panel, diálogos), el punto de guardado y el cierre de cada bloque guardado —el **fragmento**, la fila de `session_block`—, con el estado que los acompaña (`closing`, `presented`, la pausa por segundo plano y lo que un ajuste congelado lleva a la sesión siguiente). No sabe de sesiones: cada fragmento que cierra se lo da a un `FragmentSink`, que dice qué es y dónde se guarda.
- **`SessionBinding`**, sellada, la sesión con que se lee: qué texto y con qué snapshot, en qué palabra y a qué velocidad empieza, dónde van los fragmentos (es el `FragmentSink`), salir, qué intents no se atienden y si salen los avisos al empezar. Tiene dos casos: **`FreeSession`**, que es el lector de las fases 1 a 5 —abre su sesión, libre o del programa, o retoma la pedida, y la cierra al terminar el texto—, y **`StepSession`**, el paso de una sesión con plan (abajo).
- **`ReaderViewModel`**, lo de la pantalla: el estado y los eventos, los avisos, a quién va cada intent, el ajuste congelado (G12), el resumen y repetir. Lo que es propio de cada binding —terminar el texto, un ajuste congelado al volver de Ajustes, el trozo siguiente, repetir— lo decide con un `when` sobre él, y un caso nuevo no compila hasta que dice qué hace en cada uno. El bloque de calibración va sin binding.

**El lector en un paso** (fase 6; el plan, en doc. 07 §7.1–7.3; la navegación, en §4). Con `stepIndex` (y `sessionId`) la ruta lee **ese paso** de una sesión con plan ya abierta —la abrió `StartTrainingSession`— y el texto, el trozo, el modo y la configuración salen del paso, no de la navegación. `StepSession` hace con el paso lo que `FreeSession` hace con su sesión:

- **Preparar** es `PrepareStepReading`: el material con el snapshot **del paso**, la palabra de partida y el WPM —el del plan, o al retomar el del último tramo **de ese paso**—, si la velocidad va bloqueada y el papel. Un paso que ya no está pendiente, de una sesión cerrada o del modo 1 no se lee: el lector dice que el paso no está (`STEP_UNAVAILABLE`).
- **Abrir** no abre nada: el progreso del paso se repone con sus fragmentos (`StepReading.progress`) y la pasada empieza en su palabra. Retomar tras matar el proceso es esto mismo, con los fragmentos de ese paso y ningún otro. El dispositivo va a la fila de la sesión (`noteStepDevice`, en `:domain`): si el ahorro de batería está activo ahora, la sesión queda marcada (G18) y los pasos que se cierren desde entonces, fuera del análisis; en la primera lectura de la sesión, la fila toma además el refresco de la pantalla que presenta, porque «Entrenar», que la abrió, no ha pedido el modo de más refresco.
- **Cada fragmento** va a `RecordStepBlock` con su `stepIndex`, también en el punto de guardado (G17), y suma al paso y a la sesión.
- **Al terminar el texto**, `CompleteReadingStep` cierra el paso —completo solo si se vio todo— y el lector emite `StepDone`: la navegación vuelve al anfitrión de la sesión, que pregunta por el paso siguiente. Ni resumen, ni trozo siguiente, ni cuestionario, que son otros pasos; la sesión sigue abierta.
- **Nada congelado cambia a mitad** (decidido al abrir la fase 6): no hay G12. El panel no ofrece nada de lo que congela el snapshot, y dice por qué; los atajos y los gestos no lo piden (`StepLocks.lockedByPlan`); y volver de Ajustes no reabre nada ni retoca la velocidad, porque lo cambiado vale para la próxima sesión. En los dos pasos del par tampoco se cambia la velocidad: es la condición de la comparación (§3.1 del diseño).
- **Los avisos previos** (ahorro de batería, animaciones) salen en la primera lectura de la sesión y no en cada paso; se deduce de los pasos guardados, que sobreviven a la muerte del proceso. Salen también en el paso en que el ahorro de batería marca la sesión: doc. 10 §106d pide aviso y marca, y encendido a mitad deja fuera del análisis los pasos que quedan.
- **Salir**, confirmado, cierra la sesión **entera** como incompleta (`AbandonTrainingSession`) y la ruta vuelve al inicio. Si el paso llegó a leerse, se cierra antes, incompleto: lo leído queda como un paso hecho a medias y no como uno pendiente de una sesión cerrada. El refresco no cierra nada: una sesión con plan no se reabre en otra por eso, la fila lleva el de la primera lectura y cada fragmento mide su timing con el periodo de ahora; que un paso posterior se leyera con otro no queda escrito, porque el paso no guarda refresco.

El modo 1 se parte igual en lo que aplica: `ConventionalViewModel` se queda con la página, el cronómetro, las marcas de relectura y el marcapasos, y la sesión va a un `ConventionalBinding` sellado con dos casos, `FreeConventional` y `StepConventional`. No tiene pasada que sacar, porque el modo 1 no tiene punto de guardado. `StepConventional` es el paso del modo 1 de una sesión con plan —la línea base lee así sus dos textos—: se presenta con lo que el plan congeló (`conventionalPage`, en `:domain`), «he terminado» guarda la lectura como el fragmento del paso y cierra el paso completo en la misma transacción (`RecordConventionalStep`), y emite «paso hecho»; salir cierra la sesión entera. Al abrir, el dispositivo va a la sesión como en el lector (`noteStepDevice`). Su cronómetro tampoco se retoma: un paso del modo 1 interrumpido sigue pendiente, sin nada guardado, y se vuelve a leer desde el principio, como un ejercicio.

El modo con que se guarda cada paso sale de su configuración congelada con la misma función con que el lector decide cómo presentarlo (`readerMode`, en `:domain`): el paso de grupos del nivel 1, de una palabra por fijación, es palabra a palabra en el plan y en el lector, y no un modo 4 que no se vio.

El arnés vive en `feature/reader/src/test` y corre en JVM: `ReaderRig` construye el ViewModel con los puertos en memoria (`ReaderPorts.kt`) y mueve el bucle de fotograma a mano, llamando a `runner.clock.onFrame(t)` como lo hace `rememberShownItem`; `ReaderViewModelTest` y `ConventionalViewModelTest` fijan cada comportamiento con el nombre de la decisión que fija, y `ReaderStepTest` el lector en un paso, con la sesión empezada como la empieza «Entrenar» (`StartTrainingSession`) y los pasos en memoria con las mismas reglas de escritura que Room (`SessionWriteRules`). Los dobles que implementan un puerto de `:domain` delegan lo que no usan en un proxy que falla si se le llama, para que sigan compilando cuando al puerto le crezcan métodos. Lo que necesita maquetar una página —el modo 1, el modo 5, la calibración, que escribe en `android.util.Log`— corre con Robolectric.

### 2.3 El problema del tiempo (y por qué merece su propio subsistema)

Este es el punto en el que casi todas las apps de RSVP mienten sin querer.

Un `delay(100)` en una corrutina **no** produce 100 ms. Produce "al menos 100 ms", con deriva acumulativa, y luego Compose dibuja en el siguiente vsync. A 60 Hz un fotograma dura 16,67 ms, así que la petición de 100 ms se convierte en 6 o 7 fotogramas según el azar: un error de hasta el 17 % por palabra, acumulándose.

Solución, en `:engine:scheduling`:

1. **Cuantización de instantes absolutos, no de duraciones.** Se calcula el instante nominal acumulado de cada ítem (`Σ duraciones anteriores`) y se redondea **ese instante** al fotograma más cercano, usando el periodo de refresco real del display (`Display.getMode().refreshRate`, no una constante de 60). Redondear cada duración por separado y sumarlas acumula el error: a 60 Hz, 500 y 550 WPM nominales se presentan ambos a 514 WPM reales, y 800 a 720 (−10 %). Redondeando instantes, el error de cualquier ítem queda por debajo de medio fotograma y no crece a lo largo del bloque (comprobado por simulación entre 100 y 900 WPM a 60, 90 y 120 Hz: error del WPM del bloque < 0,1 %). A 120 Hz el grano baja a 8,33 ms, lo que importa mucho por encima de 500 WPM.
2. **Planificación en tiempo absoluto, no relativo.** Se calcula la línea temporal en nanosegundos desde el comienzo de su tramo. Cada fotograma se pregunta *"¿qué ítem toca en `now`?"*, en lugar de *"¿ha pasado ya la duración del ítem actual?"*. La deriva no se acumula. Se pregunta por el centro del fotograma (`indexForFrame`: el instante más medio periodo): las marcas de vsync llegan con microsegundos de ruido, y una que llega 50 µs antes del instante de un ítem lo retrasaría un fotograma entero. Las pausas no cuentan: el reloj del bloque se detiene y se reanuda donde estaba (`PresentationClock`, más abajo).

   **Tramos y segmentos** (G1 revisado, fase 1). Cada salto —retroceder, avanzar, reiniciar— reconstruye la línea temporal desde el ítem de destino, con las mismas duraciones: es un **tramo**, que empieza en el fotograma siguiente. Cambiar el WPM abre un **segmento** del bloque: plan renormalizado desde el ítem en curso y, con él, un tramo nuevo. El bloque no cambia.
3. **Registro de lo ocurrido, no de lo pedido.** `TimingRecorder` guarda, para cada aparición, el ítem (por su índice en el texto, no en el tramo), el instante de bloque del fotograma en el que apareció realmente y su instante nominal. Hay uno por bloque, dividido en segmentos: cada aparición recuerda el suyo, las estadísticas salen del bloque entero o de un segmento (`report(segment)`), y las muestras que se guardan llevan `segmentIndex` y cuentan sus instantes desde el comienzo de su segmento (G1 revisado). Al cerrar el bloque se calcula el error medio y el *jitter* **sobre instantes absolutos**: percentil 95 de |instante real − instante nominal|, por rango más cercano (el valor en la posición ⌈0,95·n⌉ de los errores ordenados). Medirlo sobre duraciones sueltas escondería la deriva: un error sistemático de 7,6 ms por palabra pasa el umbral de 1,5 fotogramas palabra a palabra, pero sobre instantes lo supera a la cuarta palabra.

   El primer ítem de cada tramo fija el origen del tramo: su error es 0 por construcción y **no entra en las estadísticas**, porque con muchos retrocesos diluiría el *jitter*. La duración real de una aparición no se conoce si la corta un tramo nuevo (un salto o un cambio de velocidad) o si sigue en pantalla cuando el bloque se cierra antes del final del texto (segundo plano, salir, un ajuste congelado): se guarda como desconocida (nula en la tabla), nunca negativa. `onShown` se llama en el fotograma y no asigna memoria: la capacidad se reserva al abrir cada tramo.
4. **Marca de validez.** Si el *jitter* p95 supera 1,5 fotogramas, el bloque se guarda con `timingValid = false` y **se excluye de los análisis experimentales**, aunque cuente como entrenamiento. Esto es lo que separa un instrumento de un juguete. El p95 del bloque se calcula sobre todas sus apariciones medidas, de todos sus segmentos; cada segmento guarda también el suyo (`block_segment`). La sesión guarda el mayor de sus bloques y es válida solo si lo son todos.

5. **El periodo de fotograma real** (fase 6). El *jitter* se mide **contra el periodo declarado**, así que un display que va a otro ritmo del que dice puede salir impecable: si la razón es entera —declarado a 60 Hz y yendo a 120— cada instante cuadra y el error es cero, pero los milisegundos de cada ítem no son los que se cree. Por eso la lectura anota además los intervalos entre fotogramas (`FrameIntervals`, alimentado por el `PresentationClock`) y compara su mediana con el periodo declarado (`FramePeriodCheck`, en `:engine:scheduling`): el resultado se guarda en `session_block.framePeriodNanos` y **no entra en `timingValid`**, que sigue significando exactamente lo mismo que en la fase 1. Es evidencia escrita, no un filtro: quién la usa para excluir lecturas lo decide la fase 8 (doc. 03 §2.4). `FrameIntervals` guarda hasta 7.200 intervalos 🟦 —30 s a 240 Hz, dos minutos a 60— y deja de anotar al llenarse, porque no puede asignar memoria por fotograma y con 20 intervalos ya hay veredicto. Los ejercicios hacen la misma comprobación sobre las fijaciones de su pasada, y ahí sí decide: `drill_result.timingValid` (doc. 04 §8.1).

```kotlin
// :engine:scheduling — esbozo
class PresentationScheduler(
    private val durationsNanos: LongArray, // duración nominal de cada ítem del texto entero, ya renormalizada
    val frameNanos: Long,                  // periodo real de refresco
    val firstItem: Int = 0,                // el tramo empieza aquí y llega al final del texto
) {
    init {
        // con minWordMillis = 60 ms y refresco ≥ 60 Hz, cada ítem dura al menos 3 fotogramas
        for (i in firstItem until durationsNanos.size) require(durationsNanos[i] >= frameNanos)
    }

    val itemCount: Int = durationsNanos.size - firstItem

    /** Instantes nominales sin cuantizar (Σ duraciones anteriores), desde el comienzo del tramo. */
    private val nominal = LongArray(itemCount + 1).also { a ->
        for (j in 0 until itemCount) a[j + 1] = a[j] + durationsNanos[firstItem + j]
    }

    /** Instantes ya cuantizados que se presentan; la última posición es el final del tramo. */
    private val timeline = LongArray(itemCount + 1) { j ->
        // se redondea el instante acumulado, no cada duración: el error no se acumula
        (nominal[j] + frameNanos / 2) / frameNanos * frameNanos
    }

    /** Ítem (índice del texto) que debe verse en [elapsedNanos] del tramo; -1 si el tramo terminó. */
    fun indexAt(elapsedNanos: Long): Int { /* búsqueda binaria sin asignaciones */ }

    /** Lo que toca en un fotograma: se pregunta por su centro, no por su marca. */
    fun indexForFrame(elapsedNanos: Long): Int = indexAt(elapsedNanos + frameNanos / 2)

    /** Instante nominal del ítem [item]. `TimingRecorder` compara el real con este, no con `timeline`:
     *  si la línea temporal estuviera mal construida, compararla consigo misma no lo detectaría. */
    fun nominalOnsetOf(item: Int): Long = nominal[item - firstItem]

    /** Un tramo nuevo de las mismas duraciones, desde [item]: lo que hace un salto. */
    fun from(item: Int) = PresentationScheduler(durationsNanos, frameNanos, item)
}
```

El reloj del bloque, también en `:engine:scheduling` para probarlo en JVM con fotogramas simulados:

```kotlin
class PresentationClock(private val recorder: TimingRecorder) {
    var elapsedNanos = 0L; private set   // tiempo de bloque, sin pausas
    var shownItem = -1; private set
    var pauseCount = 0; private set      // cada parada del reloj, sea o no una interacción
    private var origin = 0L
    private var rebase = true            // el próximo fotograma fija el origen
    private var paused = false

    fun startTramo(scheduler: PresentationScheduler) { /* reserva en el registro; arranca en el próximo fotograma */ }
    fun pause() { if (!paused) pauseCount++; paused = true }
    fun resume() { paused = false; rebase = true }

    fun onFrame(frameTimeNanos: Long): Int {
        if (paused) return currentItem() // entre pause() y resume(): ni el reloj ni el ítem se mueven
        if (rebase) { origin = frameTimeNanos - elapsedNanos; rebase = false }
        elapsedNanos = frameTimeNanos - origin
        // abre el tramo pendiente (recorder.beginTramo), pide indexForFrame(elapsed − inicio del tramo)
        // y, si el ítem cambió, recorder.onShown(item, elapsedNanos); al terminar, recorder.finish y -1
    }
}
```

Y en la UI:

```kotlin
@Composable
fun RsvpSurface(runner: BlockRunner, presenting: Boolean, /* ... */) {
    val index = remember(runner) { mutableIntStateOf(runner.currentItem) }
    // al empezar a presentar no se dibuja nada hasta el primer fotograma del bucle
    val started = remember(runner, presenting) { mutableStateOf(!presenting) }
    LaunchedEffect(runner, presenting) {
        if (!presenting) return@LaunchedEffect
        while (true) {
            val i = withFrameNanos { frameTime ->
                val shown = runner.clock.onFrame(frameTime)
                // dentro de la lambda: se dibuja en el mismo fotograma en que el reloj lo registra
                if (shown >= 0 && shown != index.intValue) index.intValue = shown
                if (!started.value) started.value = true
                shown
            }
            if (i < 0) { onBlockEnded(); break }
        }
    }
    Canvas(Modifier.fillMaxSize()) { if (started.value) { /* dibujar compiled[index] */ } }
}
```

Un primer esbozo guardaba el origen en un `var t0 = -1L` local del `LaunchedEffect` y paraba el reloj solo con la recomposición. La implementación saca el reloj a `PresentationClock`, para probarlo en JVM, y lo para de forma explícita, porque Compose entrega al menos un fotograma más después de pausar: despacha los `withFrameNanos` pendientes antes de aplicar la recomposición que corta el bucle. En el esbozo, ese fotograma de más movía el reloj y podía registrar un ítem ya en pausa. En la primera versión de `PresentationClock`, `pause()` solo pedía fijar otra vez el origen; ese fotograma lo fijaba, y al reanudar se sumaba la pausa entera al tiempo de bloque (G16, fase 1). De ahí las reglas:

- Los fotogramas entre `pause()` y `resume()` no mueven el reloj ni cambian el ítem.
- La única entrada a la presentación es el final de la cuenta atrás o del punto de fijación, y es la única que llama a `resume()`.
- Todo lo que para la lectura llama a `pause()`: un toque, el panel, los diálogos de salir y de atajos, el segundo plano y un cambio de ajuste congelado. El bucle solo corre en la fase `PRESENTING` y sin diálogo encima (`Reading.presenting`).
- `PresentationClock.pauseCount` cuenta cada parada del reloj, venga de donde venga. No es el `pauseCount` de la sesión, que cuenta las interacciones `PAUSE` (un toque, el segundo plano): abrir el panel o un diálogo para el reloj y no es una interacción. El bloque de calibración lo lleva como `pauses`, porque la verificación necesita saber si el reloj paró, no solo si alguien tocó.

El bucle (`rememberShownItem`, en `:core:ui` desde la fase 6; el esbozo de arriba es de la fase 1, cuando vivía en `RsvpSurface`) escribe el índice **dentro** de la lambda de `withFrameNanos`, como `Animatable`: así el ítem se dibuja en el mismo fotograma en que el reloj lo registra. Escrito en la continuación, salía un fotograma tarde. Y al empezar a presentar no dibuja nada hasta el primer fotograma del bucle: si no, el primer ítem salía en el fotograma de la recomposición, antes del origen del reloj (G25, fase 1). Durante la cuenta atrás y el punto de fijación no se dibuja la palabra (G23).

Detalles complementarios que también son responsabilidad de este subsistema, y que hace `PresentationWindowEffects` (en `:core:ui`, junto al bucle; lo llevan el lector, la calibración y el modo 1) mientras el lector está en pantalla, no bloque a bloque: `FLAG_KEEP_SCREEN_ON`; modo inmersivo (`WindowInsetsControllerCompat.hide`) para que una barra de navegación no desplace el ancla; y el **modo de pantalla fijado** (G8, fase 1): se pide el de más refresco entre los de la misma resolución (`preferredDisplayModeId`) y se devuelve el anterior al salir. El periodo de fotograma sale de `Display.getMode().refreshRate` (`frameNanosOf`, en `:engine:scheduling`, el mismo para el lector, el modo 1 y los ejercicios) cuando termina de medirse el texto, con ese modo ya pedido, y se guarda en la sesión (`displayRefreshHz`); una sesión que se retoma con otra tasa de refresco se cierra y sigue otra en la misma palabra.

**Avisos.** Antes del primer bloque, el lector avisa si el **ahorro de batería** está activo (`PowerManager.isPowerSaveMode`: limita la tasa de refresco; doc. 10 §106d) o si las **animaciones** están desactivadas en Opciones de desarrollador (`Settings.Global.ANIMATOR_DURATION_SCALE` a 0: puede afectar a la medición). El aviso sale una vez cada vez que se abre el lector y no impide leer. Con ahorro de batería, la sesión se guarda con `powerSaveActive = true` (G5, fase 1) y queda fuera de los análisis, aunque cuente como entrenamiento; si se retoma con el ahorro activo, se marca igual. Las animaciones solo se avisan: no dejan marca en la sesión.

**Verificación en dispositivo real** (doc. 08 §7). El bloque de calibración se abre desde Ajustes → Diagnóstico → Verificación de timing, o con el enlace `lectio://calibration` (por `adb`, con `--activity-clear-task`: sin él, Navigation reabre la actividad y el tirón salta una palabra; G24, fase 1). Pasa por el mismo camino que una lectura: 200 palabras a 400 WPM, en modo constante, sin ORP y con el tema oscuro. Una marca de 48 dp arriba a la izquierda alterna blanco y negro en cada ítem, dibujada en el mismo lienzo y el mismo fotograma que la palabra; durante la cuenta atrás no se dibuja, así que su primer cambio es la aparición del primer ítem. No deja sesión. El informe va a logcat con la etiqueta `LectioTiming`: una cabecera con `interactions` y `pauses`, el resumen de `TimingRecorder` y una línea por aparición (sin saltos, una por ítem) con `actualOnsetNanos` y `onsetErrorNanos`, desde el inicio del segmento. El procedimiento y la hoja de resultados están en `docs/timing-verification.md`; `scripts/timing/timing_check.py` hace las cuentas. **Decidido por el usuario el 19-09-2026: sin grabación a cámara lenta.** La verificación de la fase 1 es la interna, con el registro de `TimingRecorder` en el móvil; la externa, con cámara a 240 fps, queda descrita para quien quiera hacerla. Límite: sin cámara no se mide la latencia variable entre el reloj de fotogramas y lo que enseña la pantalla.

---

## 3. Estructura de módulos

```
lectio-trainer/
├── build-logic/                      # convention plugins de Gradle
│   └── convention/src/main/kotlin/
│       ├── lectio.android.application.gradle.kts
│       ├── lectio.android.library.gradle.kts
│       ├── lectio.android.compose.gradle.kts
│       ├── lectio.android.feature.gradle.kts
│       ├── lectio.jvm.engine.gradle.kts      # ← prohíbe dependencias de Android
│       ├── lectio.android.room.gradle.kts
│       └── lectio.quality.gradle.kts         # detekt y ktlint en todos los módulos
│
├── gradle/libs.versions.toml
│
├── app/                              # solo cableado: Application, NavHost, DI raíz
│
├── core/
│   ├── model/                        # tipos de dominio compartidos (Kotlin puro)
│   ├── common/                       # utilidades, Result, dispatchers
│   ├── database/                     # Room: entidades, DAOs, migraciones, esquemas (lectio.db y timing.db)
│   ├── datastore/                    # Proto DataStore de ajustes
│   ├── designsystem/                 # tema, color, tipografía, componentes base
│   ├── ui/                           # composables compartidos con estado
│   ├── i18n/                         # cadenas ES/EN, pluralización
│   └── testing/                      # reglas, fakes, datos de prueba
│
├── domain/                           # casos de uso + puertos (Kotlin puro)
│
├── engine/                           # ★ TODO Kotlin puro, cero Android
│   ├── tokenizer/                    # segmentación de palabras/frases/párrafos en español
│   ├── scheduling/                   # PresentationScheduler, PresentationClock, TimingRecorder
│   ├── rsvp/                         # duración por ítem: modo constante y modo natural
│   ├── orp/                          # estrategias de OVP/ORP
│   ├── chunking/                     # agrupación por fijaciones (programación dinámica)
│   ├── difficulty/                   # legibilidad en español, sílabas, frecuencia léxica
│   ├── adaptive/                     # controlador de tres capas + curva psicométrica
│   ├── metrics/                      # velocidad efectiva, corrección por azar, agregados
│   ├── drills/                       # generadores de ejercicios de procesamiento
│   └── ingest/                       # modelo intermedio, limpiadores, trozos y calidad (fase 2)
│
├── data/
│   ├── library/                      # textos guardados, segmentos, importación
│   ├── sessions/                     # repositorio de sesiones y eventos
│   ├── corpus/                       # carga del corpus curado desde assets
│   ├── ingest-pdf/                   # PdfBox: texto con coordenadas y fuente
│   ├── ingest-epub/                  # ZIP + XHTML
│   ├── ingest-text/                  # TXT / Markdown / texto compartido
│   └── export/                       # CSV, JSON, paquete de investigación (.zip)
│
├── qgen/                             # generadores de preguntas (enchufables)
│   ├── api/                          # interfaz QuestionGenerator + modelos
│   ├── curated/                      # corpus con preguntas escritas a mano
│   ├── local/                        # heurístico, sin red
│   ├── remote/                       # LLM con clave del usuario (ÚNICO módulo con INTERNET)
│   └── ondevice/                     # MediaPipe LLM — :feature module de entrega diferida
│
├── tracking/
│   ├── api/                          # interfaz GazeSource — se implementa ya, en fase 1
│   └── webcam/                       # implementación experimental — fase 10
│
├── feature/
│   ├── home/
│   ├── library/                      # biblioteca y ficha del texto (fase 2)
│   ├── reader/                       # los modos 1–6
│   ├── drills/                       # procesamiento, campo visual, columnas
│   ├── import/                       # importar + revisar + recortar texto
│   ├── comprehension/                # tests de comprensión y retención
│   ├── stats/                        # dashboard
│   ├── experiments/                  # preregistro, informe de un experimento y ronda de transferencia
│   ├── profile/                      # perfil, niveles, progreso
│   └── settings/
│
└── tools/
    ├── simulator/                    # app de consola JVM: simula usuarios y valida el adaptativo
    └── corpus-authoring/             # validador del JSON del corpus + informe de calidad de ítems
```

El árbol tiene **46 módulos**, sin contar `build-logic` (`docs/10` §15a hablaba de «~25»). Dos no estaban en el esbozo y nacen en la fase 2: **`engine/ingest`**, porque los limpiadores de `docs/05` §3 son Kotlin puro y los comparten el PDF, el TXT, el Markdown y el EPUB —dentro de `data/ingest-pdf` no los habrían compartido, y como motor quedan sin Android y con Kover al 85 %—, y **`feature/library`**, que el árbol no tenía aunque `docs/02` §4 navegara a `Library` y a `TextDetail`. Cada uno nace en la fase que lo estrena, y `settings.gradle.kts` solo incluye los que existen. Tras la fase 1 son 26: `app`, los ocho de `core`, `domain`, los nueve de `engine` (desde la fase 0, para fijar la frontera de Kotlin puro), `tracking:api`, `data:library`, `data:sessions` y `feature:home`, `feature:import`, `feature:reader` y `feature:settings`. Tras la fase 2 son 30, con `engine:ingest`, `data:ingest-pdf`, `data:ingest-text` y `feature:library`. Tras la fase 3 son **37**, tras la 5 **39** (`tools/simulator` y `feature/profile`) y tras la 6 **40**, con `feature/drills`, el único módulo nuevo de esa fase; tras la 7 son **41**, con `data/export`, y tras la 8 **42**, con `feature/experiments`, el único módulo nuevo de esa fase: las tres capas anteriores —los datos, el motor y la persistencia— caben en módulos que ya existían, y el 42 es donde vive **toda** la prosa de los experimentos (doc. 08 §8, capa D). Los cuatro que faltan para 46 —`qgen/remote`, `qgen/ondevice`, `data/ingest-epub` y `tracking/webcam`— nacen en las fases 9 y 10. **El trabajador de WorkManager que dispara las sondas de retención no estrena módulo: vive en `data/sessions`** (decidido el 25-09-2026, `docs/09` G294). Es la única pieza de la fase 7 para la que el árbol no tenía sitio, y `data/sessions` ya tiene las tres cosas que necesita —`Context`, Hilt y el proveedor de `RoomRetentionRepository`—, así que un `data/retention` propio habría separado el trabajador del repositorio al que llama en cada disparo. La fase 3 estrena el **31**, `tools/corpus-authoring`, antes que ningún otro: el corpus es lo primero que hay que escribir y el validador es lo que lo sostiene (docs/06 §2.3). Es Kotlin puro y no entra en el APK, y desde la fase 3 lo impide una guarda de `lectio.quality`, que es el único plugin que aplican todos los módulos: ningún módulo puede declarar una dependencia de `:tools`.

### 3.1 Estructura interna de un módulo de feature

```
feature/reader/src/main/kotlin/app/lectio/feature/reader/
├── ReaderRoute.kt            # entrada de navegación, recoge el ViewModel
├── ReaderScreen.kt           # composable sin estado, recibe UiState + (Intent)->Unit
├── ReaderViewModel.kt
├── ReaderUiState.kt          # data class + sealed interface ReaderIntent
├── components/
│   ├── RsvpSurface.kt        # palabra única con ancla ORP
│   ├── ChunkSurface.kt       # grupo de palabras
│   ├── GuidedLineSurface.kt  # línea con 2–3 zonas de fijación resaltadas
│   ├── ColumnSurface.kt      # lectura en columnas
│   ├── ProgressRail.kt
│   ├── SpeedReadout.kt
│   └── ControlSheet.kt       # panel que se oculta
└── di/ReaderModule.kt
```

Es la estructura para todos los modos. Tras la fase 1, `:feature:reader` solo tiene el RSVP: en la raíz, `ReaderRoute.kt` (también `CalibrationRoute` y `ReaderWindowEffects`), `ReaderScreen.kt`, `ReaderViewModel.kt`, `ReaderUiState.kt`, `ReaderShortcuts.kt` (atajos de teclado, G15) y `CalibrationReport.kt`; en `block/`, `BlockCompiler`, `CompiledBlock` y `BlockRunner` (§2.2 y §5); y en `components/`, `RsvpSurface` (que dibuja también el carril de progreso), `ControlSheet`, `Countdown`, `ReaderGeometry` y `BlockSummaryScreen`. No hay `di/`: los casos de uso de `:domain` se proveen en `app` (`DomainModule`) y el ViewModel es `@HiltViewModel`.

Tras la fase 6 (§2.2, «Cómo está partido el lector»), `:feature:reader` lleva los modos 1 a 5 así:

```
feature/reader/src/main/kotlin/app/lectio/feature/reader/
├── ReaderRoute.kt            # ReaderRoute, CalibrationRoute y la medida del texto
├── ReaderScreen.kt · ReaderUiState.kt · ReaderShortcuts.kt · BackKeyPress.kt
├── ReaderViewModel.kt        # la pantalla: estado, avisos, intents, G12, resumen, repetir
├── ReadingPass.kt            # la pasada: reproducción, punto de guardado (G17), cierre del fragmento
├── SessionBinding.kt         # con qué sesión se lee (sellada), FragmentSink, ReaderUseCases
├── FreeSession.kt            # la lectura que abre su sesión y la cierra al terminar
├── StepSession.kt            # el paso de una sesión con plan: lo cierra y dice «paso hecho»; StepUseCases
│                             # y StepLocks (lo que un paso no deja cambiar)
├── ReaderProgram.kt · ReaderChunks.kt   # decisiones puras: la sesión del programa y el trozo
├── ReaderDensity.kt · CalibrationReport.kt
├── block/                    # BlockCompiler, CompiledBlock, PagedBlock, Presented, GroupPlanner, BlockRunner
├── paged/                    # la página de los modos 1 y 5: PageCompiler, PageGeometry, PagedLayout
│                             # (una columna, o dos estrechas en el modo 1 con columnCount = 2)
├── components/               # RsvpSurface, PagedSurface, ProgressRail, ControlSheet, Countdown,
│                             # ReaderGeometry, ChunkPositionLabel, BlockSummaryScreen
└── conventional/             # el modo 1: ConventionalRoute, ConventionalScreen, ConventionalViewModel,
                              # ConventionalBinding (sellada: FreeConventional y StepConventional),
                              # ReadingStopwatch
```

`ReaderRoute` y `ConventionalRoute` reciben `stepIndex` y `onStepDone` para leer un paso (§2.2, «El lector en un paso»); `ConventionalRoute`, además, `columns` para el texto continuo en dos columnas (doc. 07 §2.4). Los casos de uso de un paso los provee `app` en `StepReadingModule`, junto a los de `SessionPlanModule`. Las dos rutas usan el tema del lector con los colores del tema congelado (`LectioReaderTheme`), que fija `onPrimary` con el fondo del tema: con el de la app sin color dinámico, el texto de un botón relleno salía en el morado de Material sobre el ancla.

**`:feature:experiments` (el 42, fase 8)** es la forma mínima de la estructura, y se dice porque su ausencia también es información: **tres tríos de `Route` + `Screen` + `ViewModel` + `UiState`** —`Experiments*`, `Setup*` y `Run*`— y nada más. No tiene `components/`, porque sus piezas (una cifra con su nombre, una nota pequeña, un control de subir y bajar, una opción de un grupo) son privadas de cada pantalla y ninguna se comparte con otro módulo; y no tiene `di/`, como el resto desde la fase 1: sus casos de uso los provee `app` en `ExperimentsModule`. El mapeo puro no vive en ficheros `*Mapping.kt` aparte, como en `:feature:profile`, sino en un `internal object` dentro del `UiState` de cada pantalla (`ExperimentsMapping`, `SetupMapping`, `RunMapping`): es el mismo código en otro sitio, y lo que importa —que se pruebe sin Compose y que la captura enseñe **lo mismo** que la app, y no un segundo armado— se cumple igual.

Lo que el lector comparte con los ejercicios sube a `:core:ui`, en `app.lectio.core.ui.presentation`, porque un `:feature:*` no puede depender de otro: el bucle de fotograma (`rememberShownItem`, que pregunta a un `PresentationClock` qué ítem toca), `PresentationWindowEffects` (pantalla encendida, barras ocultas y el modo de más refresco) y `deviceContext` (la máquina, como la guardan las sesiones y los resultados). Y el periodo de fotograma, `frameNanosOf`, baja a `:engine:scheduling`, con su test. Por eso `:core:ui` depende de `:engine:scheduling` y de `:domain` (el `DeviceContext` de los puertos), y la guarda de la regla 4 —`checkPresentationTiming` y las reglas de detekt— cubre, además de los motores, `:feature:reader`, `:feature:drills`, `:feature:comprehension` —que cronometra cada respuesta— y **todo** `:core:ui`, no solo ese paquete: mirar un paquete y no el módulo dejaba fuera lo que se moviera de sitio.

---

## 4. Navegación

Compose Navigation con rutas tipadas (`@Serializable`, Navigation 2.8+).

```
Home
├── Library                → TextDetail → Reader
├── Import(shared)         → Reader                       pegar texto (fase 1)
├── ImportFile(uri?)       → Reader | TextDetail          fichero y revisión (fase 2)
├── Train                  → TrainingSession ⇄ paso → Fatigue → Adjustment      sesión con plan (fase 6)
│                            paso: Warmup | Reader | Conventional | DrillRun | Comprehension
├── TrainingSession        (retomar una sesión con plan, fase 6)
├── Drills                 → DrillRun | Warmup | Conventional(columns = 2) → Comprehension → …
├── Stats                  → Chart detail
├── Experiments            → ExperimentSetup(templateId) → ExperimentRun(runId)    fase 8
├── Profile
└── Settings               → 8 subpantallas (doc. 07 §9)
```

**Regla del lector:** `Reader` es una pantalla que retiene el ciclo de vida. No se permite navegación hacia atrás accidental durante un bloque: `BackHandler` pide confirmación y marca la sesión como abandonada si se acepta. Una sesión abandonada se guarda con `completed = false` y no contamina las estadísticas.

**Los destinos de la fase 2** y sus argumentos: `Library`, `TextDetail(textId)`, `ImportFile(uri: String?)` y `Reader(textId, segmentId: String?, sessionId: String?)`. Tres detalles que no son evidentes:

- **Del lector a otro trozo** se navega sustituyendo la entrada actual (`popUpTo<Reader> { inclusive = true }`), no reutilizándola. El modelo del lector arranca una sola vez a propósito (hueco G12), así que reutilizar la entrada conservaría el modelo ya arrancado y el trozo siguiente no llegaría a leerse. «Repetir este trozo» no navega: lo resuelve el propio lector (doc. 05 §5.3).
- **Al guardar una importación** se apilan la ficha del texto y el lector sobre el inicio, con `popUpTo<Home>()`: así volver desde el lector lleva a la ficha, y volver otra vez al inicio, y nunca a la pantalla de importar, que ya no tiene nada que hacer.
- **El lector de vuelta de Ajustes**: el trozo elegido al abrir la pantalla queda fijado y no se vuelve a elegir mientras dure (doc. 05 §5.3).

**Los destinos de la fase 6: la sesión con plan y su anfitrión** (el plan, en doc. 07 §7.1–7.3). Una sesión completa, corta o de línea base no se hace en una pantalla sino en varias, una por paso, y las ordena un **anfitrión**, `TrainingSession(sessionId)`, en `:feature:profile` junto a «Entrenar». Los pasos llevan la sesión y el paso en la ruta: `Reader(…, sessionId, stepIndex)`, `Conventional(…, sessionId, stepIndex, columns)`, `Comprehension(sessionId, stepIndex = …)`, `DrillRun(drillType, sessionId, stepIndex)` y `Warmup(sessionId, stepIndex, minutes)`. Con `stepIndex`, la pantalla trabaja sobre ese paso y al terminar **no cierra la sesión**: marca el paso y emite «paso hecho». Cómo se mueve la pila:

- **Se llega** desde «Entrenar», al empezar la sesión (`onStartSession`), y desde el inicio, al retomarla (`onResumePlan`); «Entrenar» se queda debajo, para que el resumen vuelva a él al terminar. Las dos entradas, como la vuelta de un paso hecho, sustituyen al anfitrión que hubiera en la pila: nunca hay dos, ni con un doble toque en «Retomar». Cómo se mueve la pila en cada caso está en `app/.../navigation/SessionNavigation.kt`, con su test sobre un `NavHost` con las rutas de verdad.
- **El anfitrión pregunta a la base qué paso toca** (`NextStep`) cada vez que pasa a `RESUMED`, no al componerse: con la pantalla de un paso encima, la vista previa del atrás predictivo lo compone en `STARTED`, y si preguntara entonces con el último paso recién marcado cerraría la sesión con el gesto a medias. No guarda nada que no esté en la base, así que tras matar el proceso sigue por el primer paso pendiente. Tampoco barre las sesiones pendientes (G124): eso lo hace el inicio.
- **«Empezar» abre el paso encima del anfitrión.** Qué pantalla es lo decide `StepRoutes`, en `app`, por el paso: el calentamiento con sus minutos, un ejercicio por su tipo, unas preguntas en el cuestionario, y una lectura por el modo que tiene congelado —el modo 1, con o sin marcapasos y en una o dos columnas, en `Conventional`; los demás en el lector—.
- **El paso hecho vuelve a un anfitrión nuevo**: `navigate(TrainingSession(sessionId)) { popUpTo<TrainingSession> { inclusive = true } }` saca el paso y el anfitrión de debajo, así que atrás nunca lleva a un paso ya hecho, y el nuevo pregunta otra vez. **Atrás desde un paso sin terminar** vuelve al anfitrión de debajo, que al pasar a primer plano ofrece el mismo paso: un ejercicio o un calentamiento abandonados no dejan nada y se repiten enteros; unas preguntas preparadas enseñan las mismas.
- **Salir** desde el anfitrión —el botón o atrás, que preguntan— cierra la sesión como incompleta (`AbandonTrainingSession`) y vuelve al inicio, que la barre después. Atrás pregunta también mientras el anfitrión carga, que es lo que dura su transición de entrada, y tras un fallo va al inicio sin tocar la sesión; solo con la sesión ya cerrada deja pasar atrás a la pila. Salir de un paso de lectura, confirmado, también cierra la sesión entera: la pantalla del paso vuelve al anfitrión de debajo, como cualquier salida de un paso sin terminar, y este, que abrió el paso, la ve cerrada con pasos pendientes y lleva al inicio. La pantalla del paso no dice si la cerró; lo dice la base.
- **Sin pasos pendientes**, el anfitrión cierra la sesión (`FinishTrainingSession`) y la fatiga lo sustituye en la pila, como sustituye al cuestionario libre; después, el resumen, y «Terminar» vuelve a «Entrenar» o al inicio. Si el proceso murió entre el cierre y la fatiga, el anfitrión restaurado encuentra la sesión cerrada sin pasos pendientes y sigue hacia la fatiga sin volver a cerrarla; solo si la sesión no tiene todavía ni fatiga ni ajuste, porque pedirla otra vez sustituiría el informe que usó el ajuste.
- **El grafo vive aparte del `NavHost`**, en `lectioGraph` (`app/.../navigation/LectioNavHost.kt`), para poder armarlo en un test sin pintar ninguna pantalla, y lo vigilan dos guardas que el CI ejecuta: `LectioNavGraphTest`, que comprueba que todos los destinos están registrados, cuál es el de arranque y que el deep link de calibración entra; y `NavHostWiringTest`, que **lee el bytecode** del paquete y comprueba que cada destino lo pinta la pantalla de **su** módulo. La segunda existe por un fallo que el fuente no enseñaba: cuatro funciones de relleno con el nombre y la firma de las `Route` de verdad, en el mismo paquete que el `NavHost` y sin importar las auténticas, compilaban y se llevaban toda la navegación de la fase (doc. 09 §13). De ahí la regla: **ninguna `Route` de un `:feature:*` puede tener homónima en `app.lectio.trainer.navigation`**.
- **Ejercicios** ofrece, además de los ocho y el calentamiento en práctica libre, las **columnas con texto continuo** (doc. 10 §119c): `Conventional(textId, segmentId, columns = 2)` sobre el trozo de «Seguir leyendo», que es una lectura del modo 1 con sus preguntas, su fatiga y su resumen, y al terminar vuelve a Ejercicios.

**Los destinos de la fase 8: tres, y el árbol tenía cuatro.** `Experiments → ExperimentSetup(templateId) → ExperimentRun(runId)`, y **`ExperimentReport` desaparece**. La desviación es consciente y tiene un motivo: **el informe de un experimento a medias es su progreso**. Un experimento no tiene un momento en que deje de estar en curso y pase a tener informe —las plazas se van cumpliendo y las medias se rehacen con lo que hay—, así que «seguimiento» e «informe» serían los mismos números con dos nombres, y el día que una de las dos pantallas se quedara atrás se contradirían. La tercera pantalla es la misma antes y después de cerrar: cambia lo que ofrece (cerrar, la plaza que toca), no lo que enseña. Lo demás de estos tres destinos:

- **Los argumentos son primitivos, como en el resto del grafo.** `templateId` es el **nombre** del `ExperimentId` (`ExperimentId.name`), porque el enum no es `@Serializable`; `runId` es el `id` del experimento, que ya es texto. La clave del `SavedStateHandle` es literalmente `"templateId"` y `"runId"`: las dos pantallas las leen de ahí y ninguna recibe el argumento por parámetro.
- **Al preregistrar, el experimento sustituye al formulario en la pila** (`popUpTo<ExperimentSetup> { inclusive = true }`): lo primero que se ve después de preregistrar es lo que se preregistró, y atrás vuelve a la lista y no a un formulario que ya escribió el suyo —donde la única respuesta posible a «Empezar» sería la negativa de que hay otro en curso—. Lo que **no** depende de la pila es que no se escriba dos veces: eso lo garantiza el caso de uso dentro de su transacción (`AnotherInProgress`, doc. 09 G338).
- **`Experiments` es un destino de primer nivel y se abre desde el inicio**, no como consecuencia de terminar otra cosa: es la lección de G293 y G326 —declarado no es registrado, registrado no es enlazado y **enlazado no es usable**—, y este destino la recorrió entera, declarado desde la fase 0 y registrado sobre una pantalla vacía hasta la fase 8. Con él se va el último `PendingScreen` del grafo: ya no queda ningún destino sin su módulo.
- **La lista y el informe vuelven a leer en `RESUMED`**, no al componerse, por lo mismo que el anfitrión de una sesión: con una pantalla encima, la vista previa del atrás predictivo las compone en `STARTED`. En la lista importa además por una razón propia: pedirle el plan de la ronda a `PlanTransferSession` pasa por `SuggestedStart`, que **barre las sesiones pendientes**, y un barrido lanzado en la vista previa aplicaría sin comprensión ni fatiga la sesión cuyo cierre sigue abierto.
- **`ExperimentRun` sale hacia el anfitrión de una sesión con plan** (el cierre de la fase 8): «Empezar» escribe la sesión de la plaza —o la de la ronda, desde la lista— y navega a `TrainingSession`, que es el mismo destino que usan la sesión completa y la corta. Hasta el 29-09-2026 no tenía salida, y tampoco era un olvido: nadie escribía esa sesión, y un `onStartSession` que no se llamara nunca habría sido un cable a ninguna parte que mañana nadie sabría si está usado (doc. 09 G417, levantado; G305 es el mismo argumento con las sondas).

**Compartir con Lectio** (doc. 05 §2.4, doc. 10 §67b). El manifiesto declara dos filtros sobre la actividad única: `ACTION_SEND` con `text/plain`, `text/markdown`, `text/x-markdown` y `application/pdf`, y `ACTION_PROCESS_TEXT` para el menú de selección de texto del sistema. Un `EXTRA_STREAM` es un fichero y va a `ImportFile` con su URI; un `EXTRA_TEXT`, o el texto que llega por `PROCESS_TEXT`, va a pegar texto. **El texto no viaja como argumento de navegación**: un artículo compartido entero puede pasar del tamaño que admite el estado guardado de la navegación, así que lo guarda el modelo de la actividad y la pantalla lo recoge al abrirse. El fichero no se copia (doc. 10 §28a): se extrae mientras dura el permiso de lectura que concede el sistema.

---

## 5. Rendimiento: las tres cosas que pueden estropear la medición

| Riesgo | Mitigación |
|---|---|
| Recomposición innecesaria en cada fotograma | El texto de la palabra se dibuja en un `Canvas` con `drawText` sobre un `TextLayoutResult` cacheado, no con un `Text()` recompuesto. Estado en `mutableIntStateOf` (sin *boxing*) |
| Medida de texto en el hilo de UI | `TextMeasurer` precalcula el `TextLayoutResult` y el desplazamiento del ancla de **todo el texto** antes de empezar, en `Dispatchers.Default`; la misma medida sirve para todos los bloques de la sesión. Durante la presentación no se mide nada |
| Recolector de basura en mitad de un bloque | Cero asignaciones en el bucle de fotograma: `LongArray`/`IntArray` precalculados, sin `List<Pair<...>>`, sin `String.substring` por palabra |

Para el último punto, el texto se precompila a una estructura plana, un array por dato:

```kotlin
class CompiledBlock(
    val items: RsvpItems,                 // ítems del texto: tipo, palabra, token, caracteres
    val display: Array<String>,           // lo que se dibuja de cada ítem, ya recortado
    val layouts: Array<TextLayoutResult>, // medido antes de empezar
    val offsetPx: FloatArray,             // desplazamiento horizontal ya resuelto por ítem
    /* ... letra ancla, estrategia y ancla relajada por ítem */
)
```

No depende del WPM: la línea temporal no va aquí sino en el `PresentationScheduler` de cada tramo (§2.3), que se reconstruye en cada salto y en cada cambio de velocidad sin volver a medir nada (G1, fase 1).

---

## 6. Calidad y CI

- **ktlint** + **detekt** en todos los módulos (`lectio.quality`). En `engine/**`, `feature/reader/**`, `feature/drills/**` y el paquete `presentation` de `:core:ui`, detekt prohíbe importar `kotlinx.coroutines.delay` y, con resolución de tipos (`detektMain`), llamar a `Thread.sleep`, `delay` o `System.currentTimeMillis`: se mide con `System.nanoTime` o con el `frameTimeNanos` del fotograma. La tarea `detekt` del CI corre sin resolución de tipos, así que la guarda de la regla 4 que no depende de ella es **`checkPresentationTiming`** (§3.1). Desde la fase 6 mira `src/main` **entero** —`kotlin/` y `java/`— de cada `:engine:*`, de `:feature:reader`, de `:feature:drills`, de `:feature:comprehension` y de `:core:ui`; **falla si no encuentra ningún fichero**, porque un módulo que la registra y no aporta nada es la guarda pasando en silencio; y busca además `sleep(`, `SystemClock`, `postDelayed`, `Timer(` e `Instant.now(`. Sigue siendo tosca a propósito —texto, no árbol sintáctico— y su KDoc enumera lo que no ve: un alias de importación, una referencia a función, un reloj envuelto en una clase propia y cualquier fichero de un módulo que no la registre. Probada en negativo (un `sleep` importado, un `currentTimeMillis` en `src/main/java` y un módulo sin ficheros).
- **Reglas de dependencias** verificadas en el build: los módulos de Kotlin puro (`:engine:*`, `:domain`, `:core:model`) no declaran dependencias de Android ni de persistencia o interfaz (`:data`, `:feature`, `:qgen`, `:app`, `:core:database`, `:core:datastore`, `:core:designsystem`, `:core:ui`); ningún `:feature:*` depende de otro `:feature:*`. Que `INTERNET` solo esté en `:qgen:remote` (§1.3) se comprueba a mano sobre el manifiesto fusionado: no hay guarda automática.
- **Cobertura:** Kover, 85 % de líneas en cada `:engine:*` (`koverVerify`, doc. 10 §154b). **Cadenas:** `ForbiddenClaimsTest` (las frases de doc. 00 §4, en español e inglés) y `TranslationsTest` (las mismas claves en los dos idiomas), en `:core:i18n`. **Capturas:** Roborazzi en cada `:feature:*`, contra su `src/test/screenshots/` (doc. 10 §156b).
- GitHub Actions (`.github/workflows/ci.yml`): `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`. `checkPresentationTiming` va explícita porque el CI no ejecuta `check`. Los tests de migración de Room (`MigrationTest`, con un helper por base) van en `testDebugUnitTest`, con Robolectric. Todo en JVM: el CI no usa emulador, y no hay suite instrumentada.
- **Verificación de timing en dispositivo real**: no puede automatizarse en CI en condiciones realistas. Se documenta como procedimiento manual (doc. 08 §7) que hay que repetir en cada dispositivo que se use para experimentos.
