# 02 — Arquitectura, stack y estructura de carpetas

---

## 1. Stack

### 1.1 Base

| Componente | Elección | Nota |
|---|---|---|
| Lenguaje | **Kotlin 2.x** | K2. Motores en Kotlin puro (`kotlin("jvm")`), sin dependencias de Android → tests en JVM, en milisegundos, sin emulador |
| UI | **Jetpack Compose + Material 3** | `withFrameNanos`, `TextMeasurer`, `drawWithCache` |
| minSdk | **26** (Android 8.0) | `java.time`, fuentes descargables, `PdfRenderer` estable |
| targetSdk / compileSdk | La API estable más reciente | Verificar en el momento de arrancar el proyecto |
| Build | **Gradle KTS + version catalogs** (`libs.versions.toml`) + **convention plugins** en `build-logic/` | Con 25+ módulos, los convention plugins dejan de ser lujo |
| KSP | Room, Hilt | Nada de KAPT |
| DI | **Hilt** | Alternativa razonable: Koin, más simple, menos verificación en compilación |
| Asincronía | **Coroutines + Flow** | `StateFlow` para estado de UI, `Channel` para eventos de una sola entrega |
| Serialización | **kotlinx.serialization** | Corpus JSON, exportación, snapshots de configuración |
| Fechas | **kotlinx-datetime** | |

### 1.2 Persistencia

| Qué | Con qué |
|---|---|
| Sesiones, textos, preguntas, respuestas, métricas | **Room** (con KSP y esquemas exportados para tests de migración) |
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
| EPUB | **Parser propio mínimo** (ZIP + `XmlPullParser` + Jsoup) | — | Un EPUB es un ZIP con XHTML. Solo necesitamos texto plano y capítulos: la superficie de Readium (toolkit completo de lectura) es desproporcionada. Readium queda como plan B |
| HTML → texto | **Jsoup** | MIT | También sirve para Markdown renderizado y para limpiar EPUB |
| LLM en dispositivo (opcional) | **MediaPipe `tasks-genai`** | Apache-2.0 | En módulo de entrega diferida. Ver doc. 06 §5 |
| Tests | JUnit5, **Kotest** (incluida `kotest-property`), **Turbine**, **Robolectric**, **Roborazzi** | | |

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

### 2.3 El problema del tiempo (y por qué merece su propio subsistema)

Este es el punto en el que casi todas las apps de RSVP mienten sin querer.

Un `delay(100)` en una corrutina **no** produce 100 ms. Produce "al menos 100 ms", con deriva acumulativa, y luego Compose dibuja en el siguiente vsync. A 60 Hz un fotograma dura 16,67 ms, así que la petición de 100 ms se convierte en 6 o 7 fotogramas según el azar: un error de hasta el 17 % por palabra, acumulándose.

Solución, en `:engine:scheduling`:

1. **Cuantización de instantes absolutos, no de duraciones.** Se calcula el instante nominal acumulado de cada ítem (`Σ duraciones anteriores`) y se redondea **ese instante** al fotograma más cercano, usando el periodo de refresco real del display (`Display.getMode().refreshRate`, no una constante de 60). Redondear cada duración por separado y sumarlas acumula el error: a 60 Hz, 500 y 550 WPM nominales se presentan ambos a 514 WPM reales, y 800 a 720 (−10 %). Redondeando instantes, el error de cualquier ítem queda por debajo de medio fotograma y no crece a lo largo del bloque (comprobado por simulación entre 100 y 900 WPM a 60, 90 y 120 Hz: error del WPM del bloque < 0,1 %). A 120 Hz el grano baja a 8,33 ms, lo que importa mucho por encima de 500 WPM.
2. **Planificación en tiempo absoluto, no relativo.** Se calcula la línea temporal completa del bloque en nanosegundos desde `t0`. Cada fotograma se pregunta *"¿qué ítem toca en `now`?"*, en lugar de *"¿ha pasado ya la duración del ítem actual?"*. La deriva no se acumula. Las pausas no cuentan: el reloj del bloque se detiene y se reanuda donde estaba.
3. **Registro de lo ocurrido, no de lo pedido.** `TimingRecorder` guarda, para cada ítem, el instante de bloque del fotograma en el que apareció realmente. Al cerrar el bloque se calcula el error medio y el *jitter* **sobre instantes absolutos**: percentil 95 de |instante real − instante nominal|. Medirlo sobre duraciones sueltas escondería la deriva: un error sistemático de 7,6 ms por palabra pasa el umbral de 1,5 fotogramas palabra a palabra, pero sobre instantes lo supera a la cuarta palabra.
4. **Marca de validez.** Si el *jitter* p95 supera 1,5 fotogramas, el bloque se guarda con `timingValid = false` y **se excluye de los análisis experimentales**, aunque cuente como entrenamiento. Esto es lo que separa un instrumento de un juguete.

```kotlin
// :engine:scheduling — esbozo
class PresentationScheduler(
    private val items: List<TimedItem>,   // duración nominal en ns
    private val frameNanos: Long,         // periodo real de refresco
) {
    init {
        // con minWordMillis = 60 ms y refresco ≥ 60 Hz, cada ítem dura al menos 3 fotogramas
        require(items.all { it.durationNanos >= frameNanos }) { "ítem más corto que un fotograma" }
    }

    /** Instantes nominales sin cuantizar (Σ duraciones anteriores): la referencia del jitter. */
    private val nominal: LongArray = LongArray(items.size + 1).also { a ->
        for (i in items.indices) a[i + 1] = a[i] + items[i].durationNanos
    }

    /** Instantes ya cuantizados que se presentan; la última posición es el final del bloque. */
    private val timeline: LongArray = LongArray(items.size + 1) { i ->
        // se redondea el instante acumulado, no cada duración: el error no se acumula
        (nominal[i] + frameNanos / 2) / frameNanos * frameNanos
    }

    /** Índice del ítem que debe verse en [elapsedNanos]; -1 si el bloque terminó. */
    fun indexAt(elapsedNanos: Long): Int { /* búsqueda binaria sobre timeline[0 until items.size] */ }

    /** Instante nominal del ítem [i]. `TimingRecorder` compara el real con este, no con `timeline`:
     *  si la línea temporal estuviera mal construida, compararla consigo misma no lo detectaría. */
    fun nominalOnsetOf(i: Int): Long = nominal[i]

    val totalNanos: Long get() = timeline.last()
}
```

Y en la UI:

```kotlin
/** Reloj del bloque que sobrevive a las pausas. Objeto plano: escribirlo no recompone. */
private class BlockClock { var elapsedNanos = 0L; var lastShown = -1 }

@Composable
fun RsvpSurface(
    scheduler: PresentationScheduler,
    recorder: TimingRecorder,
    paused: Boolean,
    /* ... */
) {
    var index by remember { mutableIntStateOf(0) }
    val clock = remember(scheduler) { BlockClock() }
    LaunchedEffect(scheduler, paused) {
        if (paused) return@LaunchedEffect
        var t0 = -1L
        while (true) {
            val i = withFrameNanos { frameTime ->
                // al reanudar, t0 se desplaza lo que duró la pausa: el bloque sigue donde estaba
                if (t0 < 0) t0 = frameTime - clock.elapsedNanos
                clock.elapsedNanos = frameTime - t0
                val i = scheduler.indexAt(clock.elapsedNanos)
                if (i >= 0 && i != clock.lastShown) {
                    clock.lastShown = i                     // también registra el ítem 0
                    index = i
                    recorder.onShown(i, clock.elapsedNanos) // instante de bloque, sin pausas
                }
                i
            }
            if (i < 0) break
        }
    }
    // ... dibujar items[index]
}
```

Detalles complementarios que también son responsabilidad de este subsistema: `FLAG_KEEP_SCREEN_ON` durante la lectura; modo inmersivo (`WindowInsetsControllerCompat.hide`) para que una barra de navegación no desplace el ancla; y comprobar `Settings.Global.ANIMATOR_DURATION_SCALE` — si el usuario tiene las animaciones desactivadas en Opciones de desarrollador, hay que avisar de que puede afectar a la medición.

---

## 3. Estructura de módulos

```
lectio-trainer/
├── build-logic/                      # convention plugins de Gradle
│   └── convention/src/main/kotlin/
│       ├── lectio.android.application.gradle.kts
│       ├── lectio.android.library.gradle.kts
│       ├── lectio.android.feature.gradle.kts
│       ├── lectio.jvm.engine.gradle.kts      # ← prohíbe dependencias de Android
│       └── lectio.android.room.gradle.kts
│
├── gradle/libs.versions.toml
│
├── app/                              # solo cableado: Application, NavHost, DI raíz
│
├── core/
│   ├── model/                        # tipos de dominio compartidos (Kotlin puro)
│   ├── common/                       # utilidades, Result, dispatchers
│   ├── database/                     # Room: entidades, DAOs, migraciones, esquemas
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
│   ├── scheduling/                   # PresentationScheduler, TimingRecorder
│   ├── rsvp/                         # duración por ítem: modo constante y modo natural
│   ├── orp/                          # estrategias de OVP/ORP
│   ├── chunking/                     # agrupación por fijaciones (programación dinámica)
│   ├── difficulty/                   # legibilidad en español, sílabas, frecuencia léxica
│   ├── adaptive/                     # controlador de tres capas + curva psicométrica
│   ├── metrics/                      # velocidad efectiva, corrección por azar, agregados
│   └── drills/                       # generadores de ejercicios de procesamiento
│
├── data/
│   ├── library/                      # textos guardados, segmentos, importación
│   ├── sessions/                     # repositorio de sesiones y eventos
│   ├── corpus/                       # carga del corpus curado desde assets
│   ├── ingest-pdf/                   # PdfBox + pipeline de limpieza
│   ├── ingest-epub/                  # ZIP + XHTML
│   ├── ingest-text/                  # TXT / Markdown / portapapeles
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
│   ├── reader/                       # los modos 1–6
│   ├── drills/                       # procesamiento, campo visual, columnas
│   ├── import/                       # importar + revisar + recortar texto
│   ├── comprehension/                # tests de comprensión y retención
│   ├── stats/                        # dashboard
│   ├── experiments/                  # diseño y seguimiento de experimentos A/B
│   ├── profile/                      # perfil, niveles, progreso
│   └── settings/
│
└── tools/
    ├── simulator/                    # app de consola JVM: simula usuarios y valida el adaptativo
    └── corpus-authoring/             # validador del JSON del corpus + informe de calidad de ítems
```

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

---

## 4. Navegación

Compose Navigation con rutas tipadas (`@Serializable`, Navigation 2.8+).

```
Home
├── Library                → TextDetail → Reader
├── Import                 → ImportReview → Library
├── Train                  → SessionPlan → Reader → Comprehension → Fatigue → Summary
├── Drills                 → DrillRunner → DrillSummary
├── Stats                  → Chart detail
├── Experiments            → ExperimentSetup → ExperimentRun → ExperimentReport
├── Profile
└── Settings               → 8 subpantallas (doc. 07 §9)
```

**Regla del lector:** `Reader` es una pantalla que retiene el ciclo de vida. No se permite navegación hacia atrás accidental durante un bloque: `BackHandler` pide confirmación y marca la sesión como abandonada si se acepta. Una sesión abandonada se guarda con `completed = false` y no contamina las estadísticas.

---

## 5. Rendimiento: las tres cosas que pueden estropear la medición

| Riesgo | Mitigación |
|---|---|
| Recomposición innecesaria en cada fotograma | El texto de la palabra se dibuja en un `Canvas` con `drawText` sobre un `TextLayoutResult` cacheado, no con un `Text()` recompuesto. Estado en `mutableIntStateOf` (sin *boxing*) |
| Medida de texto en el hilo de UI | `TextMeasurer` precalcula el `TextLayoutResult` y el desplazamiento del ancla de **todo el bloque** antes de empezar, en `Dispatchers.Default`. Durante la presentación no se mide nada |
| Recolector de basura en mitad de un bloque | Cero asignaciones en el bucle de fotograma: `LongArray`/`IntArray` precalculados, sin `List<Pair<...>>`, sin `String.substring` por palabra |

Para el último punto, cada bloque se precompila a una estructura plana:

```kotlin
class CompiledBlock(
    val text: String,          // texto completo, una sola cadena
    val starts: IntArray,      // offset de inicio de cada ítem
    val ends: IntArray,
    val anchorPx: FloatArray,  // desplazamiento horizontal ya resuelto por ítem
    val onsetNanos: LongArray, // línea temporal absoluta
)
```

---

## 6. Calidad y CI

- **ktlint** + **detekt**, con detekt configurado para prohibir `java.lang.Thread.sleep`, `kotlinx.coroutines.delay` dentro de `:engine:scheduling` y `System.currentTimeMillis` en código de medición (debe usarse `System.nanoTime` o el `frameTimeNanos` del fotograma).
- **Regla de dependencias** verificada en el build: ningún módulo `:feature:*` depende de otro `:feature:*`; ningún `:engine:*` depende de `:data:*`.
- GitHub Actions: `assembleDebug`, `testDebugUnitTest`, `detekt`, `verifyRoborazziDebug`, tests de migración de Room. Todo en JVM: el CI no necesita emulador salvo para la suite instrumentada de timing, que se ejecuta a mano o semanalmente.
- **Verificación de timing en dispositivo real**: no puede automatizarse en CI en condiciones realistas. Se documenta como procedimiento manual (doc. 08 §7) que hay que repetir en cada dispositivo que se use para experimentos.
