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
| Build | **Gradle KTS + version catalogs** (`libs.versions.toml`) + **convention plugins** en `build-logic/` | Con 47 módulos en el árbol (§3), de los que existen 45 tras la fase 11, los convention plugins dejan de ser lujo. En la fase 1: AGP 9.4, Kotlin 2.4.20 y KSP 2.3.12. AGP 9 trae Kotlin incorporado, así que en los módulos de Android no se aplica `org.jetbrains.kotlin.android`; hace falta Android Studio Quail 4 (2026.1.4) o posterior. La compilación de publicación se firma con la clave propia de Lectio, que vive fuera del repositorio, y su `versionCode` es parte de la medida; la de depuración es otro paquete, `app.lectio.trainer.debug` (§7) |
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
| ~~Clave de API del usuario (opcional)~~ | **No hay, desde la fase 9.** El generador remoto habla con un Ollama que corre en el PC del usuario, que no pide clave, y cualquier API de pago salió del plan (doc. 10, decisiones de la fase 9). Lo que decía esta fila vale si algún día vuelve: cifrada con una clave AES no exportable del **Android Keystore** y guardada en DataStore, y no con `EncryptedSharedPreferences`, porque toda `androidx.security:security-crypto` está obsoleta desde la 1.1.0 (julio de 2025) y Google remite al Keystore directamente |
| Cola del modelo del PC (fase 9) | **Room** (`text_summary`, v11; doc. 03 §2.11) es la verdad: cada fila es a la vez el trabajo pendiente y su resultado. **WorkManager** solo la despierta, con un único trabajo para toda la cola (§2.2); su base, `androidx.work.workdb`, no se respalda (doc. 03 §5.1) |
| Textos importados grandes | Ficheros en `filesDir`, indexados en Room (no BLOBs en SQLite) |
| Corpus curado | Recurso `assets/corpus/*.json`, cargado a Room en la primera ejecución |

### 1.3 Bibliotecas externas (todas con licencia permisiva)

| Necesidad | Biblioteca | Licencia | Comentario |
|---|---|---|---|
| Extracción de texto de PDF | **PdfBox-Android** (`com.tom-roush:pdfbox-android`) | Apache-2.0 | Port de Apache PDFBox 2.0.x. Mantenimiento lento pero vivo (2.0.27.0). Es la opción realista para extraer texto **con coordenadas** en Android, que es lo que hace falta para detectar encabezados y pies |
| Miniaturas de páginas PDF | `android.graphics.pdf.PdfRenderer` | AOSP | Ya está en el sistema. No extrae texto, solo rasteriza |
| Alternativa a PdfBox | **ComposePdf** (pdfium + Compose Multiplatform) | Verificar | Más moderna; evaluar si PdfBox da problemas de tamaño o rendimiento |
| Gráficos | **Ninguna: los paneles —el de lectura y, desde la fase 12, el de fuerza— se dibujan con un `Canvas` de Compose** | — | **Vico** (`com.patrykandpatrick.vico`, Apache-2.0) entró en el catálogo en la fase 7 y **sigue declarado sin usarse**: ningún módulo lo pide y ningún fichero lo importa. De las cinco capas que pide el gráfico WPM×comprensión de doc. 07 §8.1, Vico 3 trae hecha una, y las otras cuatro eran la «capa a medida» que esta fila ya admitía (decidido el 26-09-2026, doc. 07 §8.1). Se queda en `libs.versions.toml`, y dicho que lo está, por si el gráfico crece hasta necesitar lo que sí trae: ejes con zoom, desplazamiento y marcadores |
| Markdown → texto | **commonmark-java** (`org.commonmark:commonmark` 0.30.0) con las extensiones `ext-gfm-tables` y `ext-yaml-front-matter` | BSD-2-Clause | Fase 2. Recorre el árbol del documento en lugar de adivinar con expresiones regulares: los títulos salen como títulos y el bloque de código no se confunde con prosa (doc. 05 §2.3). Las dos extensiones están porque las dos cosas aparecen en un `.md` de verdad, la tabla y el *frontmatter* |
| EPUB | **Parser propio mínimo** (ZIP + `XmlPullParser` + Jsoup) | — | **Hecho en la fase 11**, en `:data:ingest-epub` (§3, doc. 05 §2.2), tras salir del plan en la fase 9 (doc. 10 §66). Lo decidido sigue valiendo: un EPUB es un ZIP con XHTML, solo hace falta su texto, sus estilos y sus capítulos, y la superficie de Readium (toolkit completo de lectura) es desproporcionada. Readium queda como plan B. El `XmlPullParser` es el de Android: el contenedor, el paquete, el NCX y `encryption.xml` |
| HTML → texto | **Jsoup** 1.21.1 (`org.jsoup:jsoup`) | MIT | **Entra en la fase 11** (G600), solo en `:data:ingest-epub`, para el XHTML de los capítulos y el `nav.xhtml` del EPUB. La 1.21.1 y no la última porque es la que fijó G600, comprobada en Maven Central el 16-10-2026; su única dependencia, jspecify, no viaja en el APK. En `THIRD_PARTY.md`, con su licencia en los *assets* del módulo. **Solo se usa `Jsoup.parse` sobre bytes que ya están en memoria**: Jsoup sabe abrir conexiones, y la guarda de la regla 7 lo vigila (abajo). El Markdown lo sigue leyendo commonmark-java sin pasar por HTML |
| ~~LLM en dispositivo (opcional)~~ | ~~MediaPipe `tasks-genai`~~ | — | **No entra** (fase 9, doc. 10 §149c): no hay LLM en el dispositivo, el modelo local corre en el PC del usuario. MediaPipe `tasks-genai` está además en modo de solo mantenimiento, y Google remite a LiteRT-LM |
| Cliente del modelo del PC | **`java.net.HttpURLConnection`** de la plataforma | — | Fase 9, en `:qgen:remote`. **Sin biblioteca de red nueva**: son tres rutas de la API propia de Ollama (`/api/chat`, `/api/version` y `/api/tags`), y OkHttp o Ktor traerían su pila entera para eso; cada dependencia nueva es, además, un sitio más por donde podría colarse otro `INTERNET` en el manifiesto fusionado (§6). El JSON va con kotlinx.serialization, que ya estaba. El catálogo no cambió en la fase |
| Cámara (fase 12) | **CameraX** 1.6.2 (`androidx.camera`: `core`, `camera2`, `lifecycle` y `compose`) | Apache-2.0 | En `:data:strength`, y el encuadre de Compose en `:feature:strength`. La grabación no es la de CameraX (`VideoCapture` escribe MP4): el `Preview` alimenta un `MediaCodec` propio, que escribe `LFZ1` (§8.2, doc. 09 G798, G800) |
| Cliente del servicio de la fuerza (fase 12) | **OkHttp** 5.5.0 (con Okio) | Apache-2.0; lleva dentro la lista de sufijos públicos, MPL-2.0 (`THIRD_PARTY.md`) | Solo en `:data:strength-remote`: un WebSocket por sesión y la subida, que con `HttpURLConnection` no se pueden hacer. Trae su propio `INTERNET`, que la guarda de la regla 7 admite solo junto a ese módulo (§8.4, doc. 09 G802) |
| Tests | JUnit5, **Kotest** (incluida `kotest-property`), **Turbine**, **Robolectric**, **Roborazzi**; `mockwebserver3` en `:data:strength-remote` | | |

**PdfBox-Android sin BouncyCastle** (fase 2). La dependencia se declara excluyendo el grupo `org.bouncycastle`, que son 10,6 MB de los que el APK se libra: `bcprov` 8,9, `bcpkix` 1,0 y `bcutil` 0,7. PdfBox lo usa para el cifrado de clave pública y para las firmas digitales, y aquí no se lee ninguna de las dos cosas. Los tres cifrados de contraseña que se encuentran en la práctica —RC4 de 128 bits, AES de 128 y AES de 256— se descifran con el `javax.crypto` y el `java.security` de la plataforma, y eso es lo que permite quitarlo: hay un test con un PDF de cada uno de los tres que falla si alguna vez deja de ser verdad (doc. 05 §2.1).

**Material de terceros que no es biblioteca** (fase 1): las fuentes Atkinson Hyperlegible Next y Mono (SIL OFL 1.1) y la lista de frecuencias del español de FrequencyWords 2018, recortada a 5.000 formas. La fase 11 añadió **Literata** (SIL OFL 1.1, sin nombres reservados), redonda y cursiva, variable en peso y recortada al latín, solo para el lector cómodo (G590): no entra en la lista de letras del RSVP, que sería otra condición. La lista no tiene licencia permisiva sino CC BY-SA 4.0: se distribuye con la misma licencia, que es compatible con la GPL-3.0 de la publicación. Autoría, licencias y origen, en `THIRD_PARTY.md`.

**Lo que NO se añade:** ninguna biblioteca de analítica, *crash reporting* en la nube, publicidad ni red salvo la del generador remoto opcional. Los fallos se escriben en un fichero local que el usuario puede leer y adjuntar si quiere (doc. 10 §30a+b) —`FailureLog`, desde la auditoría del 02-10-2026 (§3)—; no se envían a ninguna parte. El `AndroidManifest` de la app base **no declara `INTERNET`**; el permiso vive solo en el módulo opcional `:qgen:remote`.

**Desde la fase 9 el permiso sí está en el APK**, y conviene decirlo sin rodeos: `:app` depende de `:qgen:remote` para tener el modelo del PC en el grafo, y con esa dependencia el manifiesto de `:qgen:remote` lleva al fusionado `INTERNET` y `android:usesCleartextTraffic="true"`. El manifiesto de `:app` sigue sin declarar ninguno de los dos. La única red que la app abre es la del cliente de Ollama, hacia la dirección que el usuario escribe en Ajustes, con la función encendida y el aviso de doc. 10 §147b confirmado para esa dirección; que el permiso y el texto en claro lleguen **solo** de ese módulo lo vigila una guarda automática (§6), y que el http en claro no salga de la red local, `RemoteEndpoint` (§3).

**Jsoup sabe abrir conexiones, y desde la fase 11 está en el APK** (G600). `:data:ingest-epub` solo lo llama como `Jsoup.parse(ByteArrayInputStream(bytes), null, "")`, sobre un capítulo que ya salió del ZIP, y la guarda de fuentes de `NetworkPermissionOriginTest` (§6) aprendió a cazar lo que abriría una conexión con él: `Jsoup.connect` y `Jsoup.newSession`, también como referencia (`Jsoup::connect`); sus clases de conexión (`org.jsoup.Connection`, `org.jsoup.helper.HttpConnection`) y su paquete entero; `Jsoup.parse` con una URL; las dos conexiones que da un documento ya analizado, `Document.connection()` y sus formularios (`forms()`, `expectForm`, `FormElement`); y los alias que esconden el nombre (`import org.jsoup.Jsoup as J`, un `typealias`). Cada patrón tiene su fila positiva, y `Jsoup.parse` de una cadena o de un flujo, la negativa. **Lo que no ve**, y su KDoc lo dice: un `Jsoup.parse(direccion, PLAZO)` con el plazo en una constante, que sin tipos no se distingue de `Jsoup.parse(html, BASE)`, y un `forms()` sin receptor dentro de un `with(documento)`.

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

**Leer de corrido** (fase 9; las pantallas, en doc. 07; las columnas, en doc. 03 §2.3). Es un modo de `FreeSession` y no un binding nuevo: la ruta lleva `continuous = true` y el lector decide si vale (`ContinuousReading.applies`: nunca un texto curado, ni una sesión del programa, ni un paso). Lo que cambia es qué pasa al cerrar un trozo:

```
Home · TextDetail («Seguir leyendo» de un texto propio) · ImportFile · Import (pegar)
   │  Reader(textId, continuous = true)          el trozo lo elige el lector, por el marcador del libro
   ▼
Reader ── FreeSession: una sesión READING / FREE por trozo; las que abre la tanda, con su sittingId
   │        (la que retoma al empezar conserva el suyo, nulo o de otra tanda)
   │        al cerrar un trozo, ContinuousReading con la ficha ya al día:
   │          Next(trozo) → lo abre en el mismo lector, sin navegar, sin resumen ni preguntas
   │          BookEnd(quedan N antes) · Unavailable → la tanda termina
   ▼  al parar o al llegar al final
SittingSummary  (WPM real con «sin medir» al lado; con el libro terminado y la oferta, «Responder»)
   └──► BookQuiz(textId)                        sustituye al lector en la pila (§4)
```

La **sesión sigue siendo la unidad de medida y el trozo la del libro**: cada trozo es una sesión con su snapshot, su segmento y su cierre de siempre, y lo único nuevo en la fila es la tanda (`sittingId`) y la continuación que termina su trozo (`continuedToEnd`). Por eso nada de lo que lee sesiones tuvo que cambiar salvo lo que cuenta **cuántas** hay: una tanda es una sesión de entrenamiento en el calendario de las pruebas de transferencia (`TransferSchedule.trainingSessionsIn`, doc. 08 §4.1). De corrido no se sondea (`allowProbe = false` al pedir la sugerencia), y el papel ya lo guarda la sesión.

**La cola del modelo del PC** (fase 9, doc. 10 §145–§148). Es trabajo en segundo plano y no una pantalla, y está partida por capas como cualquier otra cosa: `:domain` decide qué se envía, en qué orden y qué se guarda; `:data:sessions` pone WorkManager y Room; `:qgen:remote` pone el HTTP.

```
PresentationWindowEffects ── enter / exit ──► PresentationGate.process      (cuenta las pantallas que presentan, §2.3)
                                                    │ presenting · released
LectioApplication ── SummaryQueueGate.keepInSync ◄──┘ + los ajustes (RemoteModelAccess)
   │  OFF → cancela el trabajo · READY con la puerta libre →
   │  enqueueTouchedSince(remoteLlmAcceptedAt) → enqueueAllInPipeline() → kick()
   ▼
WorkManager «lectio-book-questions»   un solo trabajo único, red conectada, backoff exponencial desde 30 s 🟦
   ▼
SummaryQueueWorker ──► ProcessSummaryQueue (:domain) ──► BookQuestionModel (:qgen:api)
                          │  antes de cada unidad: ajustes,        └─ OllamaBookQuestionModel (:qgen:remote)
                          │  puerta, presupuesto, cola                    └─ HTTP ──► Ollama en el PC
                          ├─ text_summary     PENDING → DONE | FAILED     (doc. 03 §2.11)
                          └─ question_set · question   REMOTE_LLM, calidad B, marca +book-<nivel>
BookQuiz ── StartBookQuiz · CompleteBookQuiz ──► book_quiz · book_quiz_item   (nunca answer ni session)
```

- **El lector no sabe que hay una cola.** No encola nada al cerrar un trozo: quien encola es `SummaryQueueGate`, al arrancar la app, al cambiar los ajustes y cada vez que la puerta de la presentación se libera. Con la función lista, primero `enqueueTouchedSince` con el instante en que se confirmó el aviso —lo único que ve el primer trozo de un libro nuevo, que todavía no tiene filas—, después `enqueueAllInPipeline`, que promueve capítulos y libros de los textos que ya están en la cola sin rellenar trozos, y después `kick`. Así también se encolan los pasos de las sesiones con plan, que no pasan por el lector libre, y lo leído antes de una muerte del proceso. Una excepción en una pasada de la puerta se registra por su tipo y la puerta sigue mirando. Sin instante de confirmación no se envía nada hacia atrás: nunca `Instant.EPOCH`.
- **Un solo trabajo para toda la cola**, por nombre único: un PC con una GPU atiende en serie, y el nombre único es además la exclusión mutua, porque `text_summary` no tiene estado «en curso» (doc. 03 §2.11). `kick` no reemplaza una pasada que está corriendo —`REPLACE` cancelaría la llamada que el PC está atendiendo— y sí una que espera su backoff; la pasada que se queda sin presupuesto encadena otra detrás (`APPEND_OR_REPLACE`). La única restricción es la red: el trabajo pesado lo hace el PC.
- **Una pasada** (`ProcessSummaryQueue`) mira antes de cada unidad, en este orden, si los ajustes dejan enviar, si alguien presenta, si queda presupuesto (`PASS_BUDGET`, 6 minutos 🟦) y si queda cola. Lo que no es culpa de la fila no gasta intento: el PC apagado para la pasada y WorkManager reintenta; un 5xx o un plazo de lectura agotado salta ese texto y sigue con los demás; un modelo que falta se reintenta con backoff, para que un `ollama pull` posterior se note solo; un servidor que no es un Ollama que entienda la petición para la pasada sin reintento, y la cola espera al siguiente cambio de ajustes, arranque o liberación de la puerta. Qué escribe en cada caso, en doc. 03 §2.11.
- **Regla 1.** `:domain` solo ve puertos: `SummaryQueueScheduler` (WorkManager), `BookQuestionModel` (el cliente) y los repositorios. `android.util.Log` va en el trabajador y en `LectioApplication`, nunca en la pasada. `:data:sessions` **no depende de `:qgen:remote`**: el modelo entra en el grafo por `:app`, con el único `@Provides` de ese módulo (`RemoteModelModule`), y `:data:sessions` solo ve la interfaz de `:qgen:api`, que le llega por `:domain`.
- **El modelo del PC no entra en el `QuestionResolver`** (doc. 10 §145): su `remote` sigue sin cablear, las preguntas inmediatas de cada trozo siguen siendo las del heurístico local, y la caché del resolutor deja fuera los conjuntos marcados del libro antes de elegir (doc. 03 §2.5). Por eso ninguna pregunta del modelo mueve el adaptativo ni gasta un trozo antes del cuestionario del libro.
- **Hilt, sin ningún puerto a `null`.** La cola y su puerta van en `SummaryModule` y el cuestionario en `BookQuizDataModule`, los dos en `:data:sessions`; el marcador del libro (`ObserveBookProgress`) en `ReadingFlowModule` y los casos de uso del cuestionario en `BookQuizModule`, los dos en `:app`. `OptionalPortsTest` solo mira `app/.../di`, así que en los módulos de `:data:sessions` la guarda es no escribirlo: una cola a medio cablear no falla, se queda quieta, y los trozos esperarían para siempre sin que nada lo dijera.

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

Detalles complementarios que también son responsabilidad de este subsistema, y que hace `PresentationWindowEffects` (en `:core:ui`, junto al bucle; lo llevan el lector con su calibración, el modo 1 y, desde la fase 6, los ejercicios y el calentamiento) mientras el lector está en pantalla, no bloque a bloque: `FLAG_KEEP_SCREEN_ON`; modo inmersivo (`WindowInsetsControllerCompat.hide`) para que una barra de navegación no desplace el ancla; y el **modo de pantalla fijado** (G8, fase 1): se pide el de más refresco entre los de la misma resolución (`preferredDisplayModeId`), **también cuando ya es el actual** (G933: en una pantalla de refresco variable, `Display.getMode()` da el modo base mientras el panel baja a 30 Hz con la imagen quieta), y se devuelve el anterior al salir. El periodo de fotograma sale de `Display.getMode().refreshRate` (`frameNanosOf`, en `:engine:scheduling`, el mismo para el lector, el modo 1 y los ejercicios) cuando termina de medirse el texto, con ese modo ya pedido, y se guarda en la sesión (`displayRefreshHz`); una sesión que se retoma con otra tasa de refresco se cierra y sigue otra en la misma palabra.

**La puerta de la presentación** (fase 9). Desde la fase 9 hay trabajo en segundo plano que puede coincidir con una lectura: la cola del modelo del PC (§2.2). No temporiza nada, pero le quita CPU, memoria y red a una línea temporal que se mide con `System.nanoTime` —parsear un JSON de preguntas, abrir una conexión, guardar un conjunto—, y un fotograma perdido por eso se anotaría como un fallo de timing de la presentación. La regla 4 vista desde fuera del lector es, por tanto, **que el modelo no trabaje mientras alguien mide**, y eso lo garantiza por construcción una sola pieza:

- **`PresentationGate`** (`:domain`, Kotlin puro) cuenta cuántas pantallas que miden tiempo están compuestas ahora, y expone `presenting` (alguna presenta), `released` (sale la última) y `awaitIdle`. **Cuenta, no alterna**: dos pantallas a la vez son dos `enter` y hacen falta dos `exit`, y un `exit` de más no baja de cero. Es la única puerta de la fase: la cola no tiene cerrojo propio y ningún ViewModel toma nada.
- **La sostiene `PresentationWindowEffects`**, que ya llevaban todas las pantallas que miden, así que ninguna puede olvidarse de tomarla y el lector no sabe que existe una cola: el lector con su calibración y su resumen —el de la tanda de corrido incluido—, el modo 1, los ejercicios y el calentamiento. El cuestionario inmediato no presenta y no la toma. `enter` va **antes** de mirar la ventana —sin actividad no hay ventana que tocar, pero se sigue midiendo— y `exit` en las dos salidas, la de la ventana dentro de un `finally`: una puerta que se quedara ocupada dejaría la cola parada para siempre sin que nada fallara.
- **Quien llama al modelo** no empieza ninguna petición con la puerta ocupada (`awaitIdle` antes de cada una), la vuelve a mirar antes de **tratar** la respuesta, y si la puerta se ocupa durante una llamada la cancela: la llamada corre en carrera con la puerta, el transporte cierra la conexión (`disconnect()`, que desbloquea la lectura en curso) y la fila no se toca ni gasta intento. Es más estricto que «mientras se presentan palabras»: con el lector en pantalla —la cuenta atrás, una pausa, el resumen de la tanda— la puerta sigue ocupada, así que la cola corre al salir del lector y no entre dos trozos.
- **`PresentationGate.process`**, la del proceso, solo la leen `PresentationWindowEffects` y el enlace de Hilt que la entrega (`SummaryModule`); la pasada, quien encola y quien despierta la cola la reciben por constructor, y en los tests cada uno construye la suya. La clave del efecto es la actividad y la vista, así que un cambio de configuración da un `exit`/`enter` y un `released` espurio, que es inocuo porque quien trabaja vuelve a mirar la puerta antes de cada llamada.
- **La ventana también cuenta** (revisión adversarial de la fase 9): dos pantallas que presentan pueden estar compuestas a la vez en la misma ventana —«Siguiente trozo» navega de un lector a otro y el fundido deja los dos en pantalla—, y el efecto de la que entra corre antes que la salida de la que se va. Si cada una guardara y repusiera la ventana por su cuenta, la que sale le quitaría a la que sigue la pantalla encendida, las barras ocultas y el modo de más refresco en plena cuenta atrás. Por eso la **primera** que entra en una ventana guarda el modo que había y la prepara, y la **última** que sale lo repone; las de en medio no la tocan.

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
├── app/                              # solo cableado: Application, NavHost, DI raíz, barras del sistema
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
│   ├── ingest/                       # modelo intermedio, limpiadores, trozos y calidad (fase 2)
│   └── strength/                     # series, dudas, carga y totales de la fuerza (fase 12)
│
├── data/
│   ├── library/                      # textos guardados, segmentos, importación
│   ├── sessions/                     # sesiones y eventos; los trabajadores de WorkManager; el registro de fallos
│   ├── corpus/                       # carga del corpus curado desde assets
│   ├── ingest-pdf/                   # PdfBox: texto con coordenadas y fuente
│   ├── ingest-epub/                  # EPUB: ZIP + XmlPullParser + Jsoup (fase 11, el 44; doc. 05 §2.2)
│   ├── ingest-text/                  # TXT / Markdown / texto compartido
│   ├── export/                       # CSV, JSON, paquete de investigación (.zip)
│   ├── strength/                     # strength.db, la cámara, la grabación LFZ1 y el emparejamiento (fase 12)
│   └── strength-remote/              # el enlace con el servicio del PC de la fuerza: SEGUNDO módulo con INTERNET
│
├── qgen/                             # generadores de preguntas (enchufables)
│   ├── api/                          # interfaz QuestionGenerator + modelos
│   ├── curated/                      # corpus con preguntas escritas a mano
│   ├── local/                        # heurístico, sin red
│   ├── remote/                       # el modelo del PC del usuario con Ollama (fase 9): ÚNICO módulo con INTERNET
│   └── ondevice/                     # MediaPipe LLM — fuera del plan desde la fase 9 (doc. 10 §149c)
│
├── tracking/
│   ├── api/                          # interfaz GazeSource — se implementa ya, en fase 1
│   └── webcam/                       # implementación experimental — fase 10
│
├── feature/
│   ├── home/
│   ├── library/                      # biblioteca y ficha del texto (fase 2; rehechas en la fase 11)
│   ├── reader/                       # los modos 1–6
│   ├── bookreader/                   # el lector cómodo: un libro en páginas, fuera de la medida (fase 11, el 45)
│   ├── drills/                       # procesamiento, campo visual, columnas
│   ├── import/                       # importar + revisar + recortar texto
│   ├── comprehension/                # tests de comprensión y retención
│   ├── stats/                        # dashboard
│   ├── experiments/                  # preregistro, informe de un experimento y ronda de transferencia
│   ├── profile/                      # perfil, niveles, progreso
│   ├── strength/                     # la fuerza: encuadre, grabar, la sesión terminada, el PC (fase 12)
│   └── settings/
│
└── tools/
    ├── simulator/                    # app de consola JVM: simula usuarios y valida el adaptativo
    └── corpus-authoring/             # validador del JSON del corpus + informe de calidad de ítems
```

El árbol tenía **46 módulos**, sin contar `build-logic` (`docs/10` §15a hablaba de «~25»), y desde la fase 11 tiene **47**, con `feature/bookreader`. Dos no estaban en el esbozo y nacen en la fase 2: **`engine/ingest`**, porque los limpiadores de `docs/05` §3 son Kotlin puro y los comparten el PDF, el TXT, el Markdown y el EPUB —dentro de `data/ingest-pdf` no los habrían compartido, y como motor quedan sin Android y con Kover al 85 %—, y **`feature/library`**, que el árbol no tenía aunque `docs/02` §4 navegara a `Library` y a `TextDetail`. Cada uno nace en la fase que lo estrena, y `settings.gradle.kts` solo incluye los que existen. Tras la fase 1 son 26: `app`, los ocho de `core`, `domain`, los nueve de `engine` (desde la fase 0, para fijar la frontera de Kotlin puro), `tracking:api`, `data:library`, `data:sessions` y `feature:home`, `feature:import`, `feature:reader` y `feature:settings`. Tras la fase 2 son 30, con `engine:ingest`, `data:ingest-pdf`, `data:ingest-text` y `feature:library`. Tras la fase 3 son **37**, tras la 5 **39** (`tools/simulator` y `feature/profile`) y tras la 6 **40**, con `feature/drills`, el único módulo nuevo de esa fase; tras la 7 son **41**, con `data/export`, y tras la 8 **42**, con `feature/experiments`, el único módulo nuevo de esa fase: las tres capas anteriores —los datos, el motor y la persistencia— caben en módulos que ya existían, y el 42 es donde vive **toda** la prosa de los experimentos (doc. 08 §8, capa D). Tras la 8 faltaban cuatro para 46 —`qgen/remote`, `qgen/ondevice`, `data/ingest-epub` y `tracking/webcam`—, que el árbol daba a las fases 9 y 10. **Tras la 9 son 43**, con `qgen/remote`, el único módulo nuevo de la fase; `qgen/ondevice` y `data/ingest-epub` **salen del plan** con ella (doc. 10 §149c y §66) y se quedan en el árbol como lo que se decidió no hacer, y `tracking/webcam` sigue siendo de la fase 10. **Tras la 11 son 45**: vuelve `data/ingest-epub` (el **44**), que el árbol ya tenía, y nace `feature/bookreader` (el **45**), que no tenía. Faltan dos: `qgen/ondevice`, fuera del plan, y `tracking/webcam`, de la fase 10. **El trabajador de WorkManager que dispara las sondas de retención no estrena módulo: vive en `data/sessions`** (decidido el 25-09-2026, `docs/09` G294). Es la única pieza de la fase 7 para la que el árbol no tenía sitio, y `data/sessions` ya tiene las tres cosas que necesita —`Context`, Hilt y el proveedor de `RoomRetentionRepository`—, así que un `data/retention` propio habría separado el trabajador del repositorio al que llama en cada disparo. La fase 3 estrena el **31**, `tools/corpus-authoring`, antes que ningún otro: el corpus es lo primero que hay que escribir y el validador es lo que lo sostiene (docs/06 §2.3). Es Kotlin puro y no entra en el APK, y desde la fase 3 lo impide una guarda de `lectio.quality`, que es el único plugin que aplican todos los módulos: ningún módulo puede declarar una dependencia de `:tools`.

**`:qgen:remote` (el 43, fase 9)** es el cliente del modelo que corre en el PC del usuario con Ollama. Es **biblioteca de Android y no motor** porque el permiso `INTERNET` vive en un manifiesto, pero no usa nada de Android: el cliente es `HttpURLConnection` (§1.3). Depende solo del contrato (`:qgen:api`, donde están `BookQuestionModel`, `ModelOutcome`, `ConnectionProbe` y la marca de los conjuntos del libro) y de los modelos (`:core:model`, donde está `RemoteEndpoint`), igual que `:qgen:local`: no ve Room, ni la base, ni `:domain`. Lo que decide qué se envía y cuándo es de `:domain` (§2.2). Sus piezas: `OllamaBookQuestionModel`, que implementa el puerto; `OllamaTransport` y su implementación, `UrlConnectionTransport`; `OllamaApi` (las peticiones y los esquemas JSON que fuerzan la salida); `OllamaLimits` (el contexto, los plazos y los límites de palabras, casi todos 🟦); `Prompts` y `PromptBudget`, que estima por caracteres si la entrada cabe en el contexto antes de enviarla —Ollama no avisa: recorta por el principio y contesta sobre otro texto— y quita resúmenes previos si no cabe; `DigestParser`; `QuoteLocator`, que convierte la cita del modelo en la evidencia del texto; `TriviaFilter`, las preguntas que se aciertan sin entender el texto; `KeyVerifier`, la segunda llamada que comprueba cada clave; `Seeds`, las semillas de cada llamada, que salen de lo que la fila de la cola ya guarda y no necesitan columna; y `di/RemoteModelModule`, su único `@Provides`. Entra en el grafo **por `:app`** (`implementation(project(":qgen:remote"))`), que es lo que lleva el permiso al manifiesto fusionado (§1.3 y §6).

**El transporte es la última puerta antes de la red**, y por eso repite lo que ya se comprobó antes: si la dirección no está admitida (`RemoteEndpoint.isAllowed`: `https` a cualquier host, `http` solo a la red local) lanza sin abrir ningún socket. La red local se reconoce **por la forma del host y sin resolver ningún nombre** —10/8, 172.16/12, 192.168/16, 127/8, `::1`, `localhost`, `10.0.2.2` y los `*.local` de mDNS—, porque resolver para comprobar y resolver para conectar son dos consultas y quien controle el DNS puede contestar una privada a la primera y una pública a la segunda; y un nombre con tildes no se entiende (sin IDN): se escribe la IP o un nombre ASCII. El http se abre con `Proxy.NO_PROXY`, porque con un proxy del sistema el socket iría al proxy y el trozo viajaría en claro hasta él aunque el host de la dirección fuera local; con https se deja el del sistema. No sigue redirecciones, que llevarían la petición con el trozo dentro a un host que nadie ha comprobado. Conectar tiene 3 s y leer lo que diga quien llama —180 s un resumen, 60 s una comprobación de clave, 5 s «Probar conexión»—, cifras 🟦; un fallo antes de que `connect()` vuelva es que no se llegó al PC y uno después, que el PC aceptó la conexión y no terminó, y la cola los trata distinto (doc. 03 §2.11). Es cancelable, y nunca registra nada: ni el cuerpo que envía, que es el texto de un trozo, ni el que recibe.

**Tampoco la cola del modelo del PC estrena módulo** (fase 9), por lo mismo que las sondas: su trabajador (`SummaryQueueWorker`), quien lo programa (`WorkManagerSummaryScheduler`), quien lo despierta (`SummaryQueueGate`) y el repositorio de sus filas (`RoomSummaryRepository`) viven en `data/sessions`, que ya tenía `Context`, Hilt, WorkManager y los DAO; y el cuestionario del libro, con `RoomBookQuizRepository`, también. `androidx.work` sigue llegando solo hasta `data/sessions` y `app`: `:domain` ve la cola como el puerto `SummaryQueueScheduler` (regla 1).

**Dos piezas de la auditoría posterior a la fase 9** (02-10-2026), ninguna con módulo nuevo: siguen siendo 43.

- **`:app`, `SystemBars.kt`.** `applySystemBars(dark)` pasa a los iconos de las dos barras del sistema el tema **de la app** y no el del sistema, que es lo que decide `enableEdgeToEdge()` sin argumentos (doc. 10 §108c): con «Oscuro» en Ajustes y el sistema en claro, los iconos salían oscuros sobre el fondo oscuro de la app. Lo llama `AppChrome` cada vez que el tema cambia, y volver a llamarlo con lo mismo no cambia nada. Lo que no cubre lo dice su KDoc: en las pantallas que presentan, `PresentationWindowEffects` (`:core:ui`) oculta las barras y al salir solo las vuelve a enseñar, así que mientras se presenta el aspecto es el de la app y no el del tema congelado del lector.
- **`:data:sessions`, `FailureLog.kt`.** Tres piezas en un fichero: `FailureLog`, el `@Singleton` que inyectan `LectioApplication`, las dos puertas de las colas y el trabajador de la cola; `FailureLogFile`, su núcleo **en JVM puro** para poder probarlo sin Android —`filesDir/logs/failures.log`, escritura síncrona bajo cerrojo porque el manejador global escribe justo antes de que el proceso muera, tope de 128 KiB y nunca lanza—; y `chainedUncaughtHandler`, el manejador global que apunta el fallo y **después** lo pasa siempre al de Android. De una excepción se escriben el nombre de su clase, el de cada causa y los marcos de pila, **nunca el mensaje** (doc. 10 §30b). `:domain` lo ve como el puerto `FailureLogReader`, que es lo que inyecta Ajustes para enseñarlo (regla 1); el enlace es `data/sessions/di/FailureLogModule.kt`.

**La fase 11** (16 a 21-10-2026), la del lector cómodo, estrena dos módulos —son 45— y reparte lo demás por los que había.

- **`:data:ingest-epub` (el 44)** es el extractor de EPUB (doc. 05 §2.2): `EpubDocumentExtractor`, que implementa el puerto `DocumentExtractor` de `:domain` y entra en el `Set<DocumentExtractor>` con `@IntoSet` (`di/EpubIngestModule`), como el de PDF y el de texto. Es biblioteca de Android porque usa el `XmlPullParser` y el `ContentResolver` de la plataforma, y es el único que usa Jsoup (§1.3). Depende de `:core:model` y de `:domain`, y por `:domain` ve el modelo intermedio de `:engine:ingest`; no ve Room ni la base. Sus piezas: el ZIP y sus topes (`EpubArchive`, `EpubLimits`, `EpubPaths`), el paquete (`OpfPackage`, `XmlDocuments`), el DRM (`EpubDrm`, `TextSniffer`), el índice (`TocReaders`, `TocLayout`), el XHTML (`XhtmlReader`, `HtmlText`, `HtmlElements`, `TitleText`) y el libro (`EpubBook`, `BookLines`, `BookStructure`). Entra en el grafo por `:app`.
- **`:feature:bookreader` (el 45)** es el lector cómodo: un libro propio leído en páginas, a gusto y **fuera de la medida** (`ReadingMode.COMFORT`, doc. 03 §2.3; la pantalla, en doc. 07 §2.9). El trío de siempre —`BookReaderRoute`, `BookReaderScreen`, `BookReaderViewModel`, con su contrato en `BookReaderContract`— y, al lado, `ComfortRunner` (la sesión por trozo, el tiempo de cada página y sus guardados) y `BookReaderUseCases`. En `page/`, la página rica: los bloques del cuerpo con sus estilos, el corte en páginas por párrafos con `TextMeasurer` y su dibujo, con un núcleo que se prueba en JVM; en `bars/`, las barras; en `sheets/`, el índice y el panel «Aa»; en `tools/`, la búsqueda, las marcas, el editor de notas, la barra de selección y el diccionario, que manda el texto con `ACTION_PROCESS_TEXT` a las apps instaladas, sin red, y por eso es el único `:feature:*` con un `<queries>` en su manifiesto; en `end/`, las páginas de fin de capítulo y de fin del libro. **No presenta al ritmo de un reloj, pero mide**: el tiempo activo de cada página va con `System.nanoTime`, así que registra `checkPresentationTiming` y entra en las reglas de detekt de la regla 4 (§6); lo que espera, espera con `debounce` de Flow. `BookReaderIsolationTest` lee su `src/main` y falla si nombra algo que mida, entrene o presente: el adaptativo, la sugerencia de partida, el cierre de un bloque del RSVP o de un paso con plan, las sondas de retención o la puerta de la presentación. Sus casos de uso los provee `app` en `di/ComfortReadingModule`. Ninguna dependencia nueva.
- **Lo que comparten** la biblioteca, el inicio y el lector cómodo sube a `:core:ui`, porque un `:feature:*` no puede depender de otro: la portada (`cover/`: `CoverArt`, `BookCover`, `CoverBitmaps`, con su caché), los iconos de línea (`icons/LineIcons`), el umbral de ancho de la tableta (`layout/WindowWidth`, 700 dp), la lista de marcas y sus tonos (`marks/`), el cronómetro del tiempo activo (`reading/ReadingStopwatch`, el del modo 1, movido sin cambiarlo) y los efectos de la ventana mientras se lee en páginas —pantalla encendida y barras ocultas, **sin** la puerta de la presentación— (`ReadingWindowEffects`, junto a `PresentationWindowEffects`, que no cambia). La letra Literata va en `:core:designsystem`.
- **En `:domain`, los puertos nuevos**: los estilos y la portada (`TextAssetRepository`), la búsqueda de portadas (`CoverLookup`), los marcadores y los subrayados (`BookmarkRepository`, `HighlightRepository`) y la carpeta vigilada (`WatchedFolderSource`, con `WatchedFolder`), además de las reglas puras de la lectura en páginas —el paso entre offsets del cuerpo y palabras de un trozo (`BodyWordMap`), las dos causas nuevas de exclusión y las sondas releídas—. Sin Android (regla 1).
- **Sus implementaciones**, en los `:data:*` que ya había: en `:data:library`, los estilos y las portadas en `filesDir` (`FileTextAssetRepository`, `CoverThumbnails`) y la carpeta (`SafWatchedFolderSource`, con el recorrido puro `FolderWalk`); en `:data:sessions`, las marcas (`RoomBookmarkRepository`, `RoomHighlightRepository`, con `di/AnnotationDataModule`) y el ritmo de un libro en páginas (`di/ComfortDataModule`). `app` provee la búsqueda de portadas (`di/CoverModule`) y la carpeta (`di/WatchedFolderModule`).
**Dos módulos de la fase 12, en su rama** (capa A, 16-10-2026), con número provisional hasta que la capa G traiga la fase 11, que estrena el 44 y el 45 en la suya (doc. 09 G760):

- **`:engine:strength`, el 46.** Las reglas de la fuerza (doc. 04 §9): cerrar las series por la pausa, el ejercicio por voto, lo dudoso de las reps y de la carga, la carga desde los discos leídos, el tope de preguntas, la reconciliación con la pasada definitiva, los totales, el peso corporal vigente y el 1RM estimado. Motor como todos —`lectio.jvm.engine`, Kover al 85 % y `checkPresentationTiming`—, con `api(project(":core:model"))` porque sus reglas nombran los registros de la fuerza en su firma. No sabe nada de red ni de cámara: las aplica la tableta sobre lo que el detector del PC le da (G780).
- **`:data:strength`, el 47.** El **dueño único de `strength.db`** (G775): `RoomStrengthBackup`, que implementa el puerto `StrengthBackup` de `:data:export` —el volcado, la restauración y la actividad de la copia diaria lo usan desde `:data:sessions`, sin abrir la base—, los traductores de entidad a registro, que son los únicos, y el módulo de Hilt que provee la base, su DAO, el puerto y los ajustes de la fuerza (`strength_settings.pb`, G759). El encargo lo traía en la capa B con la cámara; nace en la A porque el volcado ya lee y escribe esa base, y la cámara y la grabación local entrarán aquí con la B, y con ellas `CAMERA`, que solo podrá venir de este módulo. Depende de `:core:model`, `:core:database`, `:core:datastore`, `:domain` y `:data:export`; lo incluye `:app`, y `:data:sessions` solo en sus tests, que restauran sobre una `strength.db` de verdad para probar que su transacción envuelve la de la lectura (G768).

La base vive en `:core:database` con las otras dos (`StrengthDatabase`, doc. 03 §7) y el proto de los ajustes, en `:core:datastore`.

**Y dos más de la capa B** (17-10-2026), también provisionales:

- **`:data:strength-remote`, el 48.** El enlace con el servicio del PC (§8.4): OkHttp, el saludo, el directo por WebSocket y la subida. Es **el segundo y último módulo con `INTERNET`** (regla 7), y depende solo de `:core:model` y `:domain`: no ve Room ni la cámara. La capa B le dio además a `:data:strength` la cámara frontal, la grabación `LFZ1`, el emparejamiento cifrado y el permiso `CAMERA`, que solo puede venir de allí (`CameraPermissionOriginTest`).
- **`:feature:strength`, el 49.** Las pantallas de la fuerza (doc. 07 §11). Depende de `:data:strength` para el encuadre —el `SurfaceRequest` de CameraX no cabe en un puerto de `:domain`—, como `:feature:settings` depende de `:data:export`; y guarda en un `@Singleton` del proceso lo que no puede morir con una pantalla: la grabación en curso y la subida.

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

**La fase 9 no estrena ningún `:feature:*`**: lo suyo cabe en los que había. `:feature:reader` gana `ContinuousReading.kt`, las decisiones puras de la lectura de corrido —si una lectura va de corrido, qué sigue al cerrar un trozo, el título de capítulo de la cuenta atrás y el resumen de la tanda—, al lado de `ReaderProgram` y `ReaderChunks`, y en `components/` el resumen de la tanda (`SittingSummaryScreen`) y la tarjeta del capítulo (`ChapterCard`). `:feature:comprehension` gana el cuestionario del libro, un trío `BookQuiz*` propio y no `Comprehension` con otro propósito, porque no es una medida y no cuelga de ninguna sesión (§4). `:feature:library` gana la tarjeta del cuestionario en la ficha (`BookQuizCard`) y `:feature:settings` la sección «Avanzado / experimental» (`AdvancedSection`, `AdvancedUiState`). Lo que comparten el inicio, la ficha y el lector —cómo se dice el lugar en el libro— va a `:core:ui` (`text/BookPlaceLabel`). Los casos de uso los provee `app` en `ReadingFlowModule` y `BookQuizModule`, y `:data:sessions` en `SummaryModule` y `BookQuizDataModule` (§2.2).

Lo que el lector comparte con los ejercicios sube a `:core:ui`, en `app.lectio.core.ui.presentation`, porque un `:feature:*` no puede depender de otro: el bucle de fotograma (`rememberShownItem`, que pregunta a un `PresentationClock` qué ítem toca), `PresentationWindowEffects` (pantalla encendida, barras ocultas y el modo de más refresco) y `deviceContext` (la máquina, como la guardan las sesiones y los resultados). Y el periodo de fotograma, `frameNanosOf`, baja a `:engine:scheduling`, con su test. Por eso `:core:ui` depende de `:engine:scheduling` y de `:domain` (el `DeviceContext` de los puertos), y la guarda de la regla 4 —`checkPresentationTiming` y las reglas de detekt— cubre, además de los motores, `:feature:reader`, `:feature:drills`, `:feature:comprehension` —que cronometra cada respuesta— y **todo** `:core:ui`, no solo ese paquete: mirar un paquete y no el módulo dejaba fuera lo que se moviera de sitio.

---

## 4. Navegación

Compose Navigation con rutas tipadas (`@Serializable`, Navigation 2.8+).

```
Home
├── Library                → TextDetail → Reader | BookQuiz(textId)           el cuestionario del libro (fase 9)
├── Import(shared)         → Reader                       pegar texto (fase 1)
├── ImportFile(uri?)       → Reader | TextDetail          fichero y revisión (fase 2)
├── Train                  → TrainingSession ⇄ paso → Fatigue → Adjustment      sesión con plan (fase 6)
│                            paso: Warmup | Reader | Conventional | DrillRun | Comprehension
├── TrainingSession        (retomar una sesión con plan, fase 6)
├── Drills                 → DrillRun | Warmup | Conventional(columns = 2) → Comprehension → …
├── Stats                  → Chart detail
├── Experiments            → ExperimentSetup(templateId) → ExperimentRun(runId)    fase 8
├── Reader(continuous)     → (trozo tras trozo, sin navegar) → BookQuiz(textId)      leer de corrido (fase 9)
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

**Los destinos de la fase 9: un argumento y un destino.** Las pantallas, en doc. 07; lo que no se ve en ellas:

- **`Reader` gana `continuous`** (por defecto, falso), y es una **petición**: quien decide si vale es el lector (`ContinuousReading.applies`), que nunca encadena un texto curado —su primera lectura gasta variantes que solo sirven para medir—, una sesión del programa con `levelId` ni un paso. Con ella el lector elige el trozo por el marcador del libro y no mira `segmentId`, así que quien la pide no tiene que saber por dónde va. La piden «Seguir leyendo» sobre un texto **propio** —la tarjeta del inicio y el botón principal de la ficha—, «Retomar» de una lectura libre de un texto propio, y **lo recién importado o pegado**: tras revisar un fichero se apilan la ficha y el lector sobre el inicio (`popUpTo<Home>()`), como antes, y un texto pegado abre el lector en lugar de la pantalla de pegar. La lista de trozos, «Repetir» y «Seguir leyendo» de un curado siguen yendo trozo a trozo. **Entre dos trozos no se navega**: el siguiente se abre en el mismo lector, con otra sesión.
- **`BookQuiz(textId)` es un destino propio y no `Comprehension` con otro propósito**: sus respuestas viven en `book_quiz_item` y no en `answer`, ni cuelgan de ninguna sesión (doc. 03 §2.11), así que ninguna media, serie, racha ni adaptativo puede contarlas aunque alguien se olvide de filtrar. Tampoco abre ni cierra nada: terminar, salir sin entregar y atrás hacen lo mismo, y volver con el mismo alcance retoma el cuestionario empezado. Se llega **desde la ficha, cuando quieras** —es la entrada que `ReachableDestinationsTest` ata por su nombre—, y desde el resumen de la tanda al terminar el libro, que lo pone **en lugar del lector** (`popUpTo<Reader> { inclusive = true }`). Las dos entradas llevan `launchSingleTop`: `StartBookQuiz` no tiene cerrojo, y un doble toque apilaría dos pantallas que crearían dos cuestionarios del mismo alcance. Lo que le falta y se arregla en Ajustes —la función apagada, sin dirección, el aviso sin confirmar, una dirección que no responde como Ollama o un modelo que el PC no tiene— abre Ajustes encima, y atrás vuelve al cuestionario, que se pone al día solo. `BookQuizViewModel` lee `textId` del `SavedStateHandle` con esa misma clave.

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

- **ktlint** + **detekt** en todos los módulos (`lectio.quality`). En `engine/**`, `feature/reader/**`, `feature/drills/**`, `feature/comprehension/**`, `feature/bookreader/**` (desde la fase 11) y `core/ui/**`, detekt prohíbe importar `kotlinx.coroutines.delay` y, con resolución de tipos (`detektMain`), llamar a `Thread.sleep`, `delay` o `System.currentTimeMillis`: se mide con `System.nanoTime` o con el `frameTimeNanos` del fotograma. La tarea `detekt` del CI corre sin resolución de tipos, así que la guarda de la regla 4 que no depende de ella es **`checkPresentationTiming`** (§3.1). Desde la fase 6 mira `src/main` **entero** —`kotlin/` y `java/`— de cada `:engine:*`, de `:feature:reader`, de `:feature:drills`, de `:feature:comprehension`, de `:core:ui` y, desde la fase 11, de `:feature:bookreader`, que no presenta al ritmo de un reloj pero cronometra el tiempo activo de cada página; **falla si no encuentra ningún fichero**, porque un módulo que la registra y no aporta nada es la guarda pasando en silencio; y busca además `sleep(`, `SystemClock`, `postDelayed`, `Timer(` e `Instant.now(`. Sigue siendo tosca a propósito —texto, no árbol sintáctico— y su KDoc enumera lo que no ve: un alias de importación, una referencia a función, un reloj envuelto en una clase propia y cualquier fichero de un módulo que no la registre. Probada en negativo (un `sleep` importado, un `currentTimeMillis` en `src/main/java` y un módulo sin ficheros).
- **Reglas de dependencias** verificadas en el build: los módulos de Kotlin puro (`:engine:*`, `:domain`, `:core:model`) no declaran dependencias de Android ni de persistencia o interfaz (`:data`, `:feature`, `:qgen`, `:app`, `:core:database`, `:core:datastore`, `:core:designsystem`, `:core:ui`); ningún `:feature:*` depende de otro `:feature:*`. Que `INTERNET` solo esté en `:qgen:remote` (§1.3) se comprobaba a mano sobre el manifiesto fusionado hasta la fase 8, porque lo único que había que ver era que **no estaba**.
- **La regla 7, con guarda automática** (fase 9): `NetworkPermissionOriginTest`, en `:app`, que corre en `testDebugUnitTest`. Con `:qgen:remote` en el grafo el permiso está de verdad, y lo que hay que vigilar pasa a ser **de dónde viene**: cualquier dependencia nueva —un SDK, una biblioteca de red— puede traerlo en su manifiesto sin tocar ningún fichero del proyecto, el fusionado lo uniría al de `:qgen:remote` sin quejarse y el APK sería igual en los dos casos. Por eso lee el **informe** del fusionado (`manifest-merger-<variante>-report.txt`), que dice quién trajo cada línea, y no el manifiesto, que solo dice qué hay; y falla si `INTERNET` o `android:usesCleartextTraffic` llegan de cualquier otro sitio que no sea `:qgen:remote`, **o si no llegan de ninguno** —`:qgen:remote` se habría salido del grafo—. Tiene además una guarda de fuentes: ningún código de producción fuera de `qgen/remote` puede nombrar las formas de abrir una conexión de la biblioteca estándar (`HttpURLConnection`, `HttpsURLConnection`, `URLConnection`, `java.net.URL` —con `\b`, para no cazar `URLEncoder`—, `Socket`, `ServerSocket`, `java.net.*`) ni las de OkHttp, Retrofit y Ktor, ni, desde la fase 11, las de Jsoup (§1.3). `app/build.gradle.kts` declara el informe y las fuentes de producción de todos los módulos como entradas del test, para que la caché de Gradle no se lo salte, y le pasa la ruta del informe por una propiedad; **sin la propiedad o sin el fichero, falla**: una guarda que no encuentra lo que mira no pasa en vacío. Probada en negativo con informes y fuentes de mentira. **Lo que no cubre**, y su KDoc lo dice: a qué host se conecta `:qgen:remote` —el texto en claro, una vez en el fusionado, vale para toda la app, porque un `network_security_config` no sabe nombrar rangos de direcciones, y la barrera es `RemoteEndpoint` antes de cada conexión (§3)—, y que busca nombres y no llamadas: un cliente de red nuevo con otros nombres lo tiene que ver quien revise la dependencia.
- **Cobertura:** Kover, 85 % de líneas en cada `:engine:*` (`koverVerify`, doc. 10 §154b). **Cadenas:** `ForbiddenClaimsTest` (las frases de doc. 00 §4, en español e inglés) y `TranslationsTest` (las mismas claves en los dos idiomas), en `:core:i18n`. **Capturas:** Roborazzi en cada `:feature:*`, contra su `src/test/screenshots/` (doc. 10 §156b).
- GitHub Actions (`.github/workflows/ci.yml`): `assembleDebug testDebugUnitTest koverVerify checkPresentationTiming detekt ktlintCheck verifyRoborazziDebug`. `checkPresentationTiming` va explícita porque el CI no ejecuta `check`. Los tests de migración de Room (`MigrationTest`, con un helper por base) van en `testDebugUnitTest`, con Robolectric. Todo en JVM: el CI no usa emulador, y no hay suite instrumentada.
- **La compilación de publicación no la compila el CI** (07-10-2026, G553): ni `assembleRelease` ni su `lintVitalRelease`, que solo corre dentro de `scripts/movil/instalar.sh`. Con AGP 9 tampoco hay `testReleaseUnitTest`, y las guardas de `:app` valen para ella solo porque ningún módulo tiene `src/release` ni `src/debug` (§7.8).
- **Verificación de timing en dispositivo real**: no puede automatizarse en CI en condiciones realistas. Se documenta como procedimiento manual (doc. 08 §7) que hay que repetir en cada dispositivo que se use para experimentos.

---

## 7. Instalar y actualizar en el móvil

Decidido el 07-10-2026, cuando el usuario pidió usar la app en su móvil y poder actualizarla. Las decisiones, **G543–G558** en doc. 09 §18; las de la revisión adversarial del mismo día, que cambió los dos scripts y corrigió G548, G550, G554 y G555, **G559–G570**, a continuación en esa misma sección; las tres de la primera instalación en el móvil del usuario, el 09-10-2026, **G573–G575**; y las de cuando la app dejó de retomar una sesión abierta con otra versión, **G571–G572** (07-10-2026, fusionadas el 21-10-2026), al final de ella; y lo que queda a salvo fuera de la app, en doc. 03 §5.3. Lo que hay que proteger es `lectio.db` en el móvil, que son meses de entrenamiento (regla 3), y la amenaza no es un fallo del código sino una regla de Android: **una app solo se actualiza con un APK firmado con la misma clave y con un `versionCode` igual o mayor**. Si falla cualquiera de las dos, Android no instala encima, y la única salida es desinstalar, que borra la base. Esta sección existe para que eso no haga falta nunca.

Son tres piezas: la firma de publicación en `app/build.gradle.kts`; `scripts/movil/crear-clave.sh`, que se ejecuta **una vez en la vida de la app** y lo ejecuta el usuario, porque la contraseña es suya; y `scripts/movil/instalar.sh`, en cada instalación o actualización. Los dos scripts son de bash y se lanzan en Git Bash, en Windows —en PowerShell, `bash` resuelve al lanzador de WSL y no ejecuta el script (G575)—. `instalar.sh` se probó contra el emulador, antes de la revisión y otra vez con el código de entonces, y el **09-10-2026 contra el móvil real**, en una primera instalación; `crear-clave.sh` se ejecutó entero ese día en una terminal del usuario, con sus preguntas y la clave de verdad, y lo que sigue sin probar son sus **negativas**: la segunda clave, el PC nuevo y `keytool` que falta (§7.4). Lo que vale para «el móvil» vale igual para la tableta, el segundo dispositivo del usuario desde la fase 11 (§7.9).

### 7.1 La clave

**Por qué la de publicación con una clave propia, y no la de depuración** (G543). La de depuración va firmada con la clave de depuración del PC que la compila, que es de ese PC y no la guarda nadie: con otro PC, o con el mismo reinstalado, la firma cambia y lo instalado deja de poder actualizarse. Además es depurable, y una compilación depurable es más lenta en Compose: lo medido con ella no es lo que mediría la de publicación. Así que lo que va al móvil es la de publicación, y su clave se guarda como se guarda lo que no tiene repuesto.

**Dónde vive y cómo la encuentra Gradle.** `crear-clave.sh` la crea en `~/lectio-clave/lectio-release.jks`: un almacén PKCS12 con una sola entrada, `lectio`, RSA de 4.096 bits y 36.500 días de validez. El certificado va dentro de cada APK y lo lee cualquiera, así que solo lleva `CN=Lectio, O=<user.name de git>`. **No está en el repositorio** —`.gitignore` ignora además `*.jks` y `*.keystore`—, y Gradle la encuentra por dos propiedades que el script anota en `~/.gradle/gradle.properties`: `lectio.signing.storeFile`, con barras normales, porque en un `.properties` la barra invertida es un escape y `C:\Users` se leería mal; y `lectio.signing.keyAlias`, que si falta vale `lectio`. `signingConfigs.release` solo se crea cuando están la ruta y la contraseña.

**La contraseña** llega por la variable `LECTIO_SIGNING_PASSWORD`, que `instalar.sh` pide en la terminal sin eco y pasa a Gradle, o por `lectio.signing.storePassword` en el mismo `gradle.properties`, si el usuario eligió guardarla al crear la clave. A `keytool` llega por `-storepass:env`, nunca como argumento. En PKCS12 la clave no tiene contraseña propia: es la del almacén. Los dos scripts la leen con `IFS= read -r -s` (G566): con el `IFS` de siempre, `read` recorta los espacios de los extremos, y una contraseña que empezara o acabara en espacio habría dejado la clave cifrada con otra que la del gestor, que es la que usarían Android Studio o Play App Signing. Lo que el `IFS=` **no** arregla es la codificación, y es lo que obliga a que la contraseña sea **solo ASCII** (G573): medido el 09-10-2026, por `read -r -s` más `export` y `-storepass:env` lo que no es ASCII llega a Java intacto, pero la misma contraseña escrita en el **prompt propio** de `keytool` —en mintty y en la consola de PowerShell— se descodifica con otra codificación y da otra cadena; ese día un `keytool -storepasswd` escrito ahí dejó el almacén protegido por una cadena que abría desde ese prompt y no por la vía de `instalar.sh`, y se arregló cambiándola a una solo ASCII. El certificado no cambió, así que la huella commiteada siguió valiendo. `crear-clave.sh` solo mira el ASCII al decidir si la guarda, **no al elegirla**: exigirlo al elegirla está apuntado como tarea aparte. **Por defecto no se guarda**: guardarla es cómodo —`instalar.sh` deja de pedirla y una sesión de Claude puede instalar sola— pero la deja en claro en un fichero que se lee a menudo. Y no se guarda aunque se pida si lleva algo que no es ASCII o una «\»: un `.properties` lee lo primero como Latin-1 y lo segundo como escape, y Gradle recibiría otra contraseña.

**La compilación de `instalar.sh` va sin la caché de configuración** (G565). El proyecto la tiene encendida (`org.gradle.configuration-cache=true` en `gradle.properties`), y una variable de entorno que lee la configuración es una entrada de la caché: la caché guardaba la contraseña en `.gradle/configuration-cache`, cifrada con una clave que está en el mismo PC. Lo que se comprobó el 07-10-2026, antes de la revisión —que no quedaba en claro (G554)—, era cierto y no protegía nada. Por eso el script compila con `--no-configuration-cache`: en una compilación suelta, la caché no ahorra nada. Una `:app:assembleRelease` lanzada a mano con la variable puesta y sin esa opción pasa por la caché, como pasaba antes la del script. Y si la contraseña se guardó en `~/.gradle/gradle.properties`, cualquier compilación con la caché encendida —`assembleDebug`, los tests, un «Run» de Android Studio— la lee al configurar, porque `app/build.gradle.kts` la busca siempre, y la deja en la caché; da igual, porque ya está en claro en ese fichero.

**Sin clave, la de publicación no se empaqueta** (G543). `packageRelease` dejaría un `app-release-unsigned.apk` que Android no instala; en su lugar se para con un mensaje que dice qué falta: la ruta —y que la crea `crear-clave.sh`— o la contraseña —y que la pide `instalar.sh`—. Solo el empaquetado: compilar la variante de publicación y su `lintVitalRelease` siguen funcionando sin la clave, y la de depuración se firma como siempre. Comprobado.

**Una sola clave, y su huella en el repositorio** (G544). `crear-clave.sh` se niega a crear otra si ya existe el fichero, si `scripts/movil/huella-clave.txt` ya guarda una huella o si `gradle.properties` ya apunta a una clave: cualquiera de las tres dice que la app ya la tiene. La huella es el SHA-256 del certificado en DER —lo que `apksigner` llama «certificate SHA-256 digest»—; es pública y no sirve para firmar, así que **va al repositorio**, en un commit del usuario tras crear la clave. Contra ella compara `instalar.sh` la firma del APK que compila y la de la app instalada, y **tiene que estar commiteada** (G561): si está en el disco y no en git, `instalar.sh` no instala nada hasta que se commitee, porque lo que impide que en otro PC se cree una segunda clave es encontrarla en el repositorio. Al terminar, el script pide **copiar la clave fuera del PC y guardar la contraseña en un gestor**: sin las dos no se puede actualizar la app del móvil sin borrar sus datos, y no hay más copias que esas.

**Un PC nuevo, con la clave recuperada de la copia** (G569). Si la clave ya está en `~/lectio-clave/` y `gradle.properties` no la apunta, a ese PC no le falta una clave, sino decirle a Gradle dónde está: `crear-clave.sh` no crea otra y da las dos líneas que faltan, `lectio.signing.storeFile` y `lectio.signing.keyAlias`. Antes decía que `instalar.sh` ya la usaba, y era falso: sin esas líneas Gradle no la encuentra. Una clave equivocada no pasaría, porque `instalar.sh` compara después la huella. Y `instalar.sh` no dice nunca que Lectio «no tiene clave todavía» cuando la tiene: con la huella en el repositorio y sin `lectio.signing.storeFile`, dice que la tiene y qué añadir; con `lectio.signing.storeFile` y sin la huella en este commit, que no se cree otra y cómo buscar el commit de la huella (`git log --all`); y solo si no hay ni lo uno ni lo otro menciona `crear-clave.sh`, después de decir que la huella puede estar en otra rama. Busca `keytool` junto a `java` —los dos de `JAVA_HOME`, o los dos del PATH— y, si falta, lo dice: antes salía que la contraseña no abría la clave, que no era lo que había que arreglar.

**Las sesiones de Claude no leen la clave** (G554). `.claude/settings.json` niega leer `**/*.jks` y `~/lectio-clave/**`, junto a los `*.keystore` que ya estaban, y la regla 9 de `CLAUDE.md` impide a una sesión instalar, actualizar, desinstalar o borrar los datos de `app.lectio.trainer` en el móvil por otro camino que `instalar.sh`; lanzar el bloque de calibración o leer logcat, como hace `/timing`, no es eso. Lo que el `deny` **no** cubre es `~/.gradle/gradle.properties`: si la contraseña se guardó allí, una sesión que lea ese fichero la ve, y ese es el precio de que pueda instalar sola, que es justo lo que pregunta `crear-clave.sh`.

### 7.2 El `versionCode` es parte de la medida

**Cada medida guarda una versión, y no siempre la de todo lo medido** (G545, con los matices de G568 y G571). `appVersionCode` es el `versionCode` del paquete instalado: en una sesión, el de cuando se **abrió** (doc. 03 §2.3); en una pasada de ejercicio, el de cuando se hizo; en un experimento, el de cuando se **preregistró**, y sus sesiones llevan la suya (doc. 03 §2.8 y §2.9). Viaja en el volcado y en `sessions.csv`, `drills.csv` y `experiments.csv`. Ni `session_step` ni `session_block` llevan el suyo, y no les hace falta, porque **una sesión no cruza una actualización** (G571): retomarla no cambia su número, así que la app no retoma una sesión abierta con otra versión que la instalada. La cierra como incompleta, igual que una caducada, en `SessionLifecycle.closeExpired`, por donde pasa antes de leerla todo lo que retoma —el inicio, el lector en los modos 2 a 5, el modo 1, el anfitrión de una sesión con plan, sus preguntas, los ejercicios y el calentamiento—, y lo que se lea después va en otra sesión, con la versión de ahora. Actualizar mata el proceso de la app, así que no hay forma de seguir una sesión a medias sin pasar por ahí. El número de una sesión es, por eso, el del código con que se leyó entera. Hasta ese arreglo, del mismo 07-10-2026, una sesión dejada a medias y retomada tras actualizar decía la versión de antes aunque lo último lo leyera la nueva, e `instalar.sh` lo avisaba al terminar (G568); al arreglarlo no había ninguna etiqueta `movil-vN`, así que ninguna sesión del móvil llegó a cruzar una actualización. Una pasada de ejercicio interrumpida no deja nada, así que la suya no cruza una actualización.

**El 1 no distingue nada.** Hasta el 07-10-2026 el número no se subió nunca: todas las compilaciones, de la fase 0 a la auditoría posterior a la fase 9, llevan 1, también la de depuración de la fase 1, que se instaló en el móvil del usuario el 19-09-2026 y que el 09-10-2026 ya no estaba allí (no consta cuándo se quitó). Un 1 no dice ni con qué código ni con qué compilación se midió, y lo único que separa esas filas es la fecha. El comentario de `releaseNumber` decía que el 1 no se había instalado en el móvil, y era falso (G570). Doc. 04 §1.1 prometía separar por `appVersionCode` las sesiones anteriores al cambio de sílabas de la fase 2, y era falso: corregido (G546). Desde entonces `versionCode` es `releaseNumber`, en `app/build.gradle.kts`, que empieza en **2**, y `versionName` es `0.N`.

**Un número, un commit.** `instalar.sh` exige los ficheros versionados sin cambios y ningún fichero sin seguimiento en lo que se compila (G561, §7.4), compila el commit en que está y, en cuanto Android dice `Success`, deja en él la etiqueta anotada `movil-vN` (G560). Un N que ya llegó al móvil no se usa nunca para otro commit, por dos motivos: el número dejaría de decir qué código abrió cada sesión, y Android **sí** deja instalar el mismo `versionCode` encima, así que otro código con el mismo número podría traer otro esquema de Room, que es la base rancia de G431. El mismo número solo se reinstala desde el commit que lleva su etiqueta.

**Y el commit tiene que contener lo último instalado** (G559). Si hay etiquetas, la más alta tiene que ser antepasada del commit que se compila (`git merge-base --is-ancestor`). Un número mayor no bastaba: un commit de una rama que no la contiene puede traer un esquema de Room más viejo que la base del móvil, Android lo dejaría entrar por el número y la app no abriría la base nunca más, porque no hay migraciones hacia abajo (regla 3). Se compila desde una rama que la contenga, y para reinstalar la última instalada, desde su propia etiqueta; una anterior no se puede: su commit no contiene la última, y Android no deja bajar de versión. Lo vieron dos lentes de la revisión a la vez.

**`--nueva-version`** es lo que hay que usar cada vez que hay código nuevo: sube el número en un commit propio, `chore(app): versión N para el móvil`, que solo toca `app/build.gradle.kts`. El número se decide **después de leer el móvil** (G560): uno más que el mayor entre `releaseNumber`, la última etiqueta y la versión instalada, salvo que el de `releaseNumber` no tenga etiqueta y sea mayor que la última y que la instalada: entonces instala ese sin subirlo. Esa excepción cubre una compilación que falla después del commit: el commit se queda, sin etiqueta, y la pasada siguiente instala ese mismo número. Contar la instalada cubre lo contrario, una versión que entró en el móvil y no llegó a etiquetarse. Antes la etiqueta se ponía después de releer la versión instalada, que necesita el cable, y una instalación que se quedaba sin ella —un cable suelto, un Ctrl+C— dejaba un bucle sin salida: el mismo número sin etiqueta pedía `--nueva-version`, `--nueva-version` volvía a elegir ese número porque no tenía etiqueta, y el mensaje decía que no se había instalado nunca, que era falso. Ahora la etiqueta va justo detrás de `Success`, y si aun así falta, el mensaje del mismo número sin etiqueta da las dos salidas: `--nueva-version`, que sube a N+1, o etiquetar a mano el commit del que salió la del móvil, si se sabe.

**Las etiquetas son del clon local** hasta que se suben, y es en ellas donde `instalar.sh` mira qué números están usados y qué tiene que contener el commit: por eso termina recordando `git push origin HEAD movil-vN`. En un clon sin ellas, el script solo sabe lo que lee del móvil, y la comprobación de G559 no tiene contra qué hacerse.

### 7.3 La de depuración es otra app (G550, G563)

`buildTypes.debug` lleva `applicationIdSuffix = ".debug"` y `versionNameSuffix = "-dev"`: la de depuración es `app.lectio.trainer.debug`, versión `0.N-dev`, con su propia base. Con el mismo paquete, la de depuración —firmada con la clave del PC— y la de publicación serían una sola app con dos firmas, y un «Run» de Android Studio con el móvil conectado acabaría ofreciendo desinstalar la de publicación para seguir, que borra sus datos; ninguna comprobación de `instalar.sh` cubre eso, porque no pasa por él. Siendo dos apps conviven, y lo medido con una compilación depurable no cae en la base de verdad. Además, la de depuración lleva el mismo N aunque se compile con cambios sin commitear, así que en ella el número no identifica ningún código (doc. 03 §2.3); sus sesiones solo se juntan con las del móvil si se restaura allí un volcado suyo. El espacio de nombres no cambia: para lanzarla por `adb`, el componente va entero, `app.lectio.trainer.debug/app.lectio.trainer.MainActivity`. Comprobado en el emulador, antes de la revisión: se instala al lado de la de publicación sin tocarla.

**Y no se confunden en el mismo móvil** (G563). La de depuración se llama **«Lectio dev»** en el lanzador: `android:label` es el marcador `${appLabel}`, que `app/build.gradle.kts` pone a `@string/app_name` en la de publicación y a «Lectio dev» en la de depuración. Y deja su copia diaria en **`Documents/Lectio-dev`**, no en `Documents/Lectio`: lo decide `MediaStoreDocumentsFolder.folderFor` por el paquete instalado —el que acaba en `.debug`—, porque la app no tiene una bandera de compilación que lo diga, y lo vigila un test de propiedad (`MediaStoreDocumentsFolderTest`). Antes las dos escribían `lectio-full-AAAA-MM-DD.json` en la misma `Documents/Lectio` —MediaStore renombraba la segunda a «(1)»—, el aviso de fecha de `instalar.sh` tomaba una por otra y al restaurar nada decía de cuál era cada una: «cada una con los suyos», como decía G550, era falso para la copia diaria. `instalar.sh` copia solo `Documents/Lectio` (§7.5). Comprobado tras la revisión con `aapt2` sobre los dos APK: la de publicación se llama «Lectio» (`app.lectio.trainer`, 0.6) y la de depuración «Lectio dev» (`app.lectio.trainer.debug`, 0.2-dev). La carpeta `Documents/Lectio-dev` la cubre el test de propiedad, pero no se ha visto a la de depuración escribir su copia diaria en un dispositivo.

### 7.4 Qué hace `instalar.sh`, y en qué orden

```
bash scripts/movil/instalar.sh                   # la versión que dice app/build.gradle.kts
bash scripts/movil/instalar.sh --nueva-version   # sube la versión en un commit propio e instala esa
bash scripts/movil/instalar.sh -s SERIE          # elige el dispositivo; un emulador, solo así o con ANDROID_SERIAL
bash scripts/movil/instalar.sh --sin-copia       # sin la copia previa de §7.5
```

**Nunca desinstala ni baja de versión** (G547): instala con `adb install -r`, que reemplaza conservando los datos, sin `-d` (bajar de versión) ni `-t`. Lo que no entra así no entra, y en cuanto algo no cuadra **se para antes de tocar el móvil** y dice por qué. Busca él solo sus herramientas —el SDK en `ANDROID_HOME`, `ANDROID_SDK_ROOT` o la carpeta por defecto de Android Studio; `adb`; `java` y `keytool`, del mismo JDK, en `JAVA_HOME` o en el PATH, y si falta `keytool` lo dice (G569); el `apksigner.jar` de las `build-tools` más recientes— y no lee `local.properties`. Las comprobaciones, en este orden:

1. **La huella, commiteada** (G561): `scripts/movil/huella-clave.txt` tiene que estar en git, no solo en el disco. Si no está en este commit, el mensaje distingue si el PC tiene clave o no, y nunca dice que Lectio no la tiene cuando la tiene (§7.1, G569).
2. **El árbol limpio** (G548, G561): los ficheros versionados sin cambios, y **ningún fichero sin seguimiento en lo que se compila** —las rutas con `src/`, los `*.gradle.kts`, `gradle/`, `build-logic/`, cualquier `schemas/` y los `gradle.properties`; lo que `.gitignore` ignora no cuenta—. Un `.kt`, un esquema de Room, un JSON del corpus o un módulo de Hilt nuevos sin `git add` entrarían en el APK, y la etiqueta nombraría un commit que no los tiene. Esta es la comprobación que para el caso normal de la base rancia de G431: un esquema de Room que ya escribió antes una compilación de depuración y que no está en git, que en el móvil sería una versión de esquema sin su forma final, de la que solo se sale borrando los datos (doc. 03 §4). La guarda de después de compilar (paso 13) no lo ve, porque compilar no lo cambia.
3. **Que el commit contenga lo último instalado** (G559, §7.2): la etiqueta `movil-vN` más alta tiene que ser antepasada de este commit.
4. **El dispositivo** (G562). Sin `-s` (ni `ANDROID_SERIAL`), tiene que haber uno solo, listo: si alguno está sin autorizar o desconectado no elige ninguno, aunque haya otro listo, porque elegir podría ser elegir el que no era; con varios listos, pide `-s`; y si el único es un emulador —por su serie `emulator-*` o por `ro.kernel.qemu`—, se para: en un emulador solo instala si se le nombra, con `-s` o con `ANDROID_SERIAL`, que el script toma como una elección explícita. Antes podía instalar en el emulador creyendo que era el móvil. Después, que el elegido esté listo y tenga Android 8 o posterior.
5. **La versión objetivo**, decidida después de leer la instalada en `dumpsys package` (G560, §7.2): al menos 2; no menor que la última `movil-vN`; que ese N no esté etiquetado en otro commit (si lo está, pide `--nueva-version`); que la instalada no sea más nueva; y que, si es la misma, la etiqueta de ese N esté en este commit; si no lo está, el mensaje da las dos salidas.
6. Si Lectio ya está instalada, que **no esté en primer plano** (G551), porque `install -r` mata el proceso y una lectura en marcha se cortaría a medias.
7. **La firma de la instalada**: saca su `base.apk` y compara su certificado con la huella. Si no coincide, se para sin tocarla, y lo que dice depende de si es depurable. **Si no lo es**, aconseja **no** desinstalarla para arreglarlo y remite a §7.6: lo que esta versión puede restaurar es un volcado de la v10, la v11 o la v12. **Si lo es** —la reconoce por la marca `DEBUGGABLE` de Android—, antes de pararse copia sus datos al PC con `run-as`, que solo los lee, dice que no hay camino escrito para pasar sus sesiones a la de publicación y deja la decisión al usuario: si no tiene nada que conservar, desinstalarla él desde los ajustes del móvil; el script no desinstala nunca (G564, §7.6).
8. **La clave**: que `gradle.properties` diga dónde está —si no, dice que Lectio tiene clave y qué dos líneas añadir (G569)—, que el fichero exista y que la contraseña **abra el almacén** (`keytool -list`). Lo que **no** comprueba es la contraseña de la **clave privada**, que es la que Gradle usa para firmar (`keyPassword = signingPassword`): en PKCS12 se da por que son la misma, y que en este almacén lo son lo dice una pasada entera —el 09-10-2026 se firmó e instaló la 0.2 con la contraseña verificada solo contra el almacén, y tras dos `keytool -storepasswd`—. Verificarla, como exigir ASCII al elegirla (§7.1), está apuntado como tarea aparte (G574).

Solo entonces actúa:

9. Copia `Documents/Lectio` del móvil al PC y, si el móvil lo da, dice de cuándo es lo más reciente que había (§7.5).
10. Con `--nueva-version`, hace el commit del número (§7.2).
11. Compila `:app:assembleRelease` con `--no-configuration-cache` (§7.1, G565), que ejecuta también `lintVitalRelease`.
12. **Que el checkout siga en el mismo commit y en la misma rama** (G561): otra sesión en el mismo checkout puede cambiar de rama mientras se compila, y lo compilado no sería ese commit. Si cambiaron, se para sin instalar.
13. **Que compilar no haya cambiado nada que git vea** (G548): compara `git status --porcelain --untracked-files=all` de antes y de después, así que cuenta también lo nuevo sin seguimiento, y si algo cambió se para sin instalar y dice qué. Queda para lo que escriba la propia compilación de publicación; lo que ya estaba antes de compilar lo para el paso 2. G548 le atribuía el caso normal del esquema de Room, y no lo veía (G561).
14. Comprueba el APK: que su `versionCode` sea el objetivo y que su firma dé la huella.
15. **Otra vez, que Lectio no esté en primer plano** (G568): compilar tarda minutos, y en ese rato se puede haber abierto una lectura.
16. Instala. Si Android lo rechaza, traduce el motivo —otra firma, una versión más nueva, rechazado en la pantalla del móvil, sin espacio— y repite que no se desinstale nada.
17. **En cuanto Android dice `Success`**, deja la etiqueta anotada `movil-vN` en el commit, con el modelo, la serie y la fecha, si no la tenía ya (G560): si algo falla después, el número ya consta como usado. Guarda el APK en `~/lectio-copias/apk/lectio-0.N-<commit>.apk`, para cuando no se pueda recompilar: lo instala el usuario a mano con `adb install -r` —nunca con `-d`—, que también conserva los datos, y Android solo lo deja entrar con la misma clave y un `versionCode` igual o mayor que el instalado. Una sesión de Claude no lo instala (regla 9).
18. Relee la versión instalada y comprueba que es la objetivo.
19. Al terminar recuerda subir el commit y la etiqueta, y tras una primera instalación, lo de §7.7. Tras una actualización avisaba además de que una sesión dejada a medias se podía retomar con la versión con que se abrió (G568); desde que la app no la retoma, ya no hay nada que avisar (§7.2, G571).

**Cómo está escrito, por lo que costó** (G558). Con `set -o pipefail`, un `| grep -q` o un `| head -1` que deja de leer antes de tiempo mata de SIGPIPE a quien escribe, y la tubería «falla» aunque haya encontrado lo que buscaba: con la salida larga de `dumpsys`, la comprobación de Lectio en primer plano podía darse por superada sin mirar. Lo que dice el móvil se guarda entero en una variable y se filtra con un solo proceso. Y `adb` se llama sin la conversión de rutas de Git Bash, que convertiría `/sdcard/…` en una ruta de Windows.

**Probado el 07-10-2026, con el código de antes de la revisión**, en un emulador limpio (AVD `Lectio_Prueba`, Android 16, API 36) con dos claves de usar y tirar creadas con `crear-clave.sh`: la primera instalación de la 2; un texto pegado y leído —una sesión— que sobrevive a la actualización a la 3 con `--nueva-version`; Android rechazando la 2 encima de la 3 (`INSTALL_FAILED_VERSION_DOWNGRADE`); la reinstalación de la misma versión desde el mismo commit; y el script parándose con un número ya usado en otro commit, con Lectio en primer plano, con la instalada firmada con otra clave, con el APK firmado con otra clave, sin contraseña y sin terminal, con la contraseña equivocada, desde un commit más viejo que la última etiqueta y con la instalada más nueva.

**Y otra vez el mismo día, con el código de entonces** (`instalar.sh` de los commits `467107ed` y `2a638539`; después, `5752e581` lo volvió a tocar), en el mismo emulador, con la clave de usar y tirar, desde un worktree aparte y con `ANDROID_HOME`. Sin `-s` y con solo el emulador conectado, se para porque el único dispositivo es un emulador (G562). Con `-s`, la 4 instalada y el commit diciendo 2, se para por la instalada más nueva. Con un fichero sin seguimiento en `data/export/src/main/kotlin`, se para y lo nombra (G561). `bash instalar.sh -h` desde `scripts/movil` da la ayuda, que antes fallaba fuera de la raíz. `--nueva-version` con la 4 instalada copia `Documents/Lectio` y dice de cuándo es lo más reciente, con su nombre, su fecha y su hora (G567), sube a la 5 en un commit propio, compila sin la caché de configuración (G565), instala, etiqueta en cuanto Android dice `Success` (G560) y avisa al final de la sesión a medias (G568): unos 3 min 40 s desde un worktree nuevo. Con la 5 instalada sin etiqueta, el mismo commit y sin bandera, se para y da las dos salidas, y con `--nueva-version` sube a la 6 y la instala, sin bucle (G560). Con la última etiqueta en un commit que `HEAD` no contiene, se para porque el commit no contiene lo último instalado (G559). El texto pegado con la 2 y su sesión siguen ahí tras 2 → 3 → 4 → 5 → 6, y `aapt2` da los dos nombres de §7.3 (G563). Y en el AVD `Pixel_7`, que tiene una Lectio de depuración vieja (`app.lectio.trainer`, versión 1, `DEBUGGABLE`, con datos), el script la reconoce, copia sus datos con `run-as` a un `.tar` en `~/lectio-copias` —2 MB, 41 entradas: `databases/lectio.db` y `timing.db` con sus `-wal` y `-shm`, `files/datastore/user_settings.pb`…—, se para con el mensaje de G564 y la app queda intacta, en la versión 1.

**Sin probar con el código de aquel día**: la parada si el commit o la rama cambian mientras compila (paso 12); la segunda comprobación de primer plano (paso 15; la primera se probó antes de la revisión); un dispositivo sin autorizar junto a otro listo; `keytool` que falta; los mensajes nuevos de `crear-clave.sh`; y la verificación de timing por el enlace profundo, que se probó con el APK de antes de la revisión (§7.7). **Probado en el móvil real el 09-10-2026**, con el script tal como está hoy (`3bfc60bc`, con `5752e581` dentro, que es su **única** pasada): `crear-clave.sh` entero en una terminal del usuario —sus preguntas y la lectura con `IFS= read` (G566)— y la **primera instalación** de la 2 en su Pixel 7 físico (Android 17, API 37), que no tenía ninguna Lectio, con la etiqueta `movil-v2` sobre `3bfc60bc` y el APK en `~/lectio-copias/apk/`. Por lo mismo, allí no se ejercitaron la copia previa, el rescate con `run-as`, la parada por firma distinta ni **ninguna actualización**. **Sin probar nunca**: las negativas de `crear-clave.sh` —la segunda clave, el PC nuevo, `keytool` que falta— y una copia diaria escrita por la app de verdad; `/sdcard/Documents/Lectio` todavía no existe en el móvil.

Para repetirlo sin tocar nada de verdad, cinco variables cambian dónde leen y escriben los dos scripts y qué etiquetas usan: `LECTIO_CLAVE_DIR`, `LECTIO_GRADLE_PROPERTIES`, `LECTIO_HUELLA_FILE`, `LECTIO_COPIAS_DIR` y `LECTIO_ETIQUETA` (el prefijo, `movil-v` por defecto); con otra `LECTIO_HUELLA_FILE`, `instalar.sh` no exige que la huella esté commiteada. Y el emulador hay que nombrarlo, con `-s` o con `ANDROID_SERIAL`: si es el único dispositivo conectado, el script no lo elige solo (paso 4).

### 7.5 La copia previa, y lo que no cubre (G549, G567)

Si Lectio ya está instalada y no se pasa `--sin-copia`, antes de commitear o compilar nada el script copia `/sdcard/Documents/Lectio` entera a `~/lectio-copias/<fecha_hora>-antes-de-la-N/`, y si no puede copiarla no instala. Después dice, **siempre que el móvil lo da**, de cuándo es lo más reciente que había en esa carpeta: su nombre y la fecha y la hora que el móvil da al fichero (`stat`), escritas en la zona horaria del PC, y que lo leído después no está en ninguna copia (G567). Antes solo avisaba cuando el nombre de la última `lectio-full-*.json` no era de hoy, y una copia diaria de hoy escrita antes de leer callaba. Porque **la copia diaria no es una foto de ahora**: la escribe un trabajo diario, solo los días con actividad, y una vez escrita la de hoy no se rehace hasta mañana (doc. 03 §5.1 y §5.2). Una al minuto se pide en Ajustes → Datos → «Exportar el volcado (.json)», **guardándola en `Documents/Lectio`** y volviendo a ejecutar el script, que copia esa carpeta entera. Antes el consejo no decía dónde guardarla, y llevaba a un fichero que el script ni copiaba ni reconocía.

Lo que la copia no cubre, dicho en voz alta (el detalle, en doc. 03 §5.3):

- **No es la base**, sino lo que la app ha exportado. La de publicación no es depurable, así que `adb run-as` no entra en sus datos y `lectio.db` no se puede sacar por `adb`. En una depurable sí entra, y el script la copia antes de pararse (§7.6).
- **Es esa carpeta y nada más.** Una exportación a mano entra solo si se guardó en ella, y la copia diaria de la de depuración, que va a `Documents/Lectio-dev` (§7.3), no se copia.
- **En Android 8 y 9 no hay copia diaria** (doc. 03 §5.2); si la carpeta no existe o está vacía, el script lo dice, recuerda exportar a mano y guardarlo en `Documents/Lectio`, y sigue.
- **El volcado no lleva los cuerpos de los textos propios ni los ajustes** (doc. 03 §5), así que restaurarlo no los repone (§7.6).
- **Nadie la poda**: la app no rota ni borra esa carpeta, y `~/lectio-copias/` crece con cada actualización. Las dos las limpia el usuario.
- **Probada con un fichero puesto a mano**, antes de la revisión, porque WorkManager no deja adelantar la copia diaria: una escrita por la app de verdad no se ha visto. El aviso de ahora, que lee la fecha con `stat`, se probó en el emulador con el código de después de la revisión: dio el nombre, la fecha y la hora de lo más reciente (§7.4).

### 7.6 Si la clave se pierde, o la instalada lleva otra firma (G555, G564)

Ninguna versión firmada con la clave de Lectio entra encima de una app firmada con otra, y la única salida es la que borra los datos. Cuando la instalada no es depurable, `instalar.sh` se para, aconseja no desinstalarla y recuerda que, si tiene Ajustes → Datos, lo que esta versión puede restaurar es un volcado de la v10, la v11 o la v12. El camino se hace sabiendo qué se lleva, y en este orden:

1. **Exportar** el volcado (Ajustes → Datos → «Exportar el volcado (.json)») y sacarlo del móvil. Pide una compilación que tenga con qué exportar y cuyo volcado se restaure aquí (abajo).
2. **Desinstalar**, a mano y el usuario: `instalar.sh` no lo hace nunca.
3. **Instalar** con `instalar.sh`, que lo verá como primera instalación.
4. **Restaurar** nada más instalar y antes de leer nada (Ajustes → Datos → «Elegir un volcado y restaurar»): con progreso propio en el móvil, el perfil y los niveles de la copia no se restauran, para no pisar los de aquí.

**Lo que no vuelve.** Los cuerpos de los textos propios: la biblioteca los enseña y no se abren hasta reimportar el mismo documento, que repone el cuerpo sin duplicar nada (doc. 03 §5.1); los de los curados los repone la carga del corpus al arrancar. Los ajustes, que no van en el volcado: la presentación, la hora del aviso, la dirección del modelo del PC y su aviso confirmado vuelven a los de fábrica, y el permiso de los avisos era de la instalación borrada. Y, si en lugar de exportar en el momento se usa la última copia diaria, lo leído después de ella. **Solo se restaura un volcado de la v10, la v11 o la v12** (`FullJsonReader`, doc. 03 §5); cualquier otra versión se rechaza (`WrongSchema`) sin escribir nada.

**Si la clave se perdió**, además: `crear-clave.sh` se niega a crear otra mientras el repositorio guarde la huella vieja o `gradle.properties` apunte a la clave vieja (§7.1). Las dos cosas se quitan a mano, sabiendo que la clave nueva no actualiza nada de lo firmado con la vieja —tampoco los APK guardados en `~/lectio-copias/apk/`—, y la huella nueva se commitea como la primera vez.

**Si la instalada es de depuración, puede ser la de la fase 1**: la de la verificación interna de timing del 19-09-2026 (doc. 08 §8, fase 1; `docs/timing-verification.md`), firmada con la clave de depuración del PC y con el paquete de entonces, `app.lectio.trainer`. En el móvil del usuario **no estaba**: el 09-10-2026, en la primera instalación, no había ninguna Lectio, así que nada de este párrafo se ejercitó allí y sigue probado solo en el AVD `Pixel_7` (§7.4). `instalar.sh` se para en ella por la firma y, **antes de pararse, copia sus datos tal cual al PC** (G564): como es depurable, `adb exec-out run-as` entra en su carpeta, y la deja en un `.tar` en `~/lectio-copias/<fecha_hora>-lectio-depurable-vN.tar`; si `run-as` no responde, lo dice. Probado con el código de después de la revisión en el AVD `Pixel_7`, sobre una de depuración vieja con datos, que quedó intacta (§7.4). Es una copia para que desinstalarla, si el usuario lo decide, no sea perder lo que tenga, y no un camino: **el de arriba no le sirve**. Esa compilación no tiene Ajustes → Datos —la exportación llegó el 26-09-2026, en la fase 7— y su base es la v1, y esta versión solo restaura volcados de la v10, la v11 y la v12. **No hay ningún camino escrito que pase sus sesiones a la de publicación**, tampoco desde el `.tar`. Por eso el script ya no manda a «Ajustes → Datos», como hacía antes de la revisión, y G555 y `CLAUDE.md`, que daban ese camino por posible, quedan corregidos. Lo que guarde son sesiones libres, que no cuentan para niveles ni series (doc. 10 §168), y las cifras de aquella verificación no se registraron. **Lo decide el usuario, nunca el script**: conservarla, y entonces la de publicación no entra en ese móvil, o desinstalarla a mano, y la de publicación entra como primera instalación. Solo una de depuración de la fase 8 en adelante exporta un volcado que se restaura.

### 7.7 La primera vez en un móvil (G552)

Tras una primera instalación, el script recuerda tres cosas que no puede hacer él:

- **Lectio sin restricciones de batería** —en una Samsung, además, fuera de «Apps en suspensión»—: si no, el sistema se lleva los avisos de las pruebas de retención y la copia diaria. Lo recuerda desde el 21-10-2026.
- **La verificación de timing** de doc. 08 §7, que toca en cada dispositivo nuevo y antes de medir nada: Ajustes → Diagnóstico → «Verificación de timing», con el ahorro de batería apagado, porque limita la tasa de refresco, y con un bloque de prueba antes, para pulsar «Entendido» en el aviso de pantalla completa del sistema, que sale la primera vez. **Se verifica la de publicación**, que es la que mide: la skill `/timing` ya no instala nada en el móvil, y un `installDebug` no serviría, porque es otra app (§7.3). Comprobado en el emulador, con el APK de antes de la revisión, que el enlace profundo `lectio://calibration` funciona en la de publicación y escribe `LectioTiming` en logcat; con el de ahora no se ha repetido. Sus cifras (0,251 y 0,478 fotogramas) no dicen nada del móvil.
- **Los avisos de las pruebas de retención.** La app no pide sola el permiso de las notificaciones: el interruptor de las sondas viene encendido y la hora del aviso, en «Sin aviso». Se dan en Ajustes → Entrenamiento, con «Hora del aviso» y «Permitir los avisos».

### 7.8 Lo que el CI no ve, y Google Play (G553, G556)

- **El CI no compila la de publicación**: ejecuta `assembleDebug` (§6). `lintVitalRelease` solo corre dentro de `assembleRelease`, o sea solo en `instalar.sh`; el 07-10-2026 salió «No issues found». Un defecto que solo vea ese lint aparece al instalar y no en el CI. `isMinifyEnabled` sigue en falso: la minificación se afina al preparar la publicación.
- **`ExpiredTargetSdkVersion` es fatal en `lintVital`.** El día que Google Play exija un `targetSdk` mayor que el 36 —fijado a propósito, §1.1—, `assembleRelease` se parará aunque el APK vaya al móvil por `adb` y no a Play. Hay que decidirlo entonces.
- **Con AGP 9 no hay `testReleaseUnitTest`** (G556): `android.onlyEnableUnitTestForTheTestedBuildType` vale `true`, y solo la de depuración tiene tests unitarios. Las guardas de `:app` —`NetworkPermissionOriginTest` entre ellas (§6)— miran `src/main` y el informe del fusionado de depuración, y eso vale para la de publicación **solo porque ningún módulo tiene `src/release` ni `src/debug`** y ninguno declara una dependencia solo para la de publicación: las dos salen de las mismas fuentes. No hay que crearlos; y `.gitignore` ignora cualquier carpeta `release/`, así que un `src/release` ni siquiera llegaría al repositorio, y ninguna revisión lo vería.
- **Al publicar en Google Play** (doc. 10 §163), a Play App Signing se sube **esta misma clave**, y no se deja que Google genere otra: con otra, la versión de Play no actualizaría la instalada a mano, y se volvería a §7.6. Por la misma regla de Android, el primer `versionCode` de Play tendrá que seguir la serie de las `movil-vN`.

### 7.9 La tableta (fase 11, G618, G659)

El segundo dispositivo del usuario es una **Samsung Galaxy Tab S10 FE (SM-X620)**, con Android 16 (API 36) y una pantalla de 1800 × 2880 px a 320 dpi, es decir **900 × 1440 dp**, medido en la propia tableta el 17-10-2026. Es el tamaño de las maquetas de la tableta, y el que usan las capturas de tableta (`w900dp-h1440dp`). Desde 700 dp de ancho la biblioteca va en dos paneles, con la ficha al lado, y el lector cómodo limita el renglón a unos 65 caracteres; el umbral de 700 dp se queda como estaba, y la tableta queda muy por encima. La clase de ancho sale de `screenWidthDp`, sin dependencia nueva. Solo vertical, como en el móvil: el manifiesto y el `targetSdk` no cambian (§1.1).

**Instalar en ella es lo mismo que en el móvil**: con `instalar.sh` y nada más (regla 9), la misma clave y la misma serie de números, porque el `versionCode` es de la app y no del dispositivo. Con el móvil conectado a la vez, el script no elige ninguno y pide la serie (paso 4 de §7.4):

```
bash scripts/movil/instalar.sh -s SERIE_DE_LA_TABLETA
```

La etiqueta `movil-vN` es del commit, y se pone la primera vez que ese N entra en un dispositivo: instalar el mismo N en el otro no la vuelve a poner, así que su mensaje nombra solo el primero. Desde el 21-10-2026 los mensajes del script dicen «la tableta» o «el móvil» según lo que haya conectado, por `ro.build.characteristics`, y el aviso de que no hay nada conectado da también la ruta de las opciones de desarrollo de una tableta Samsung.

**La de publicación no se ha instalado todavía en la tableta**: la única etiqueta es `movil-v2`, la del Pixel 7. Allí está la de **depuración**, «Lectio dev» (`app.lectio.trainer.debug`), que se instaló en la fase 12 y no se toca: es otra app, con su propia base y su copia diaria en `Documents/Lectio-dev` (§7.3), y `instalar.sh` no la instala, no la actualiza y no la mira. La primera vez que la de publicación entre en la tableta será una primera instalación, con lo de §7.7.
## 8. La fuerza: el servicio del PC y el enlace (fase 12)

Escrito con la capa B de la fase 12 (16 y 17-10-2026), después de compilarla, ampliado con la D (17-10-2026): la sesión en vivo (§8.8) y el cable USB como camino del usuario (§8.9), con la E: los clips y el borrado (§8.10), con la C1: el detector (§8.11), y con la C2a: el lector de los discos (§8.12). El contrato de los dos lados, byte a byte y mensaje a mensaje, es **`pc/fuerza/protocol.md`**, con sus ejemplos sintéticos en `pc/fuerza/protocol/examples/`: aquí va el porqué y el reparto. Las decisiones, G798–G811, G812–G821, G822–G832, de la revisión G833–G845, de la C1 G846–G852 y de la C2a G853–G885 (G866–G885, de su revisión), en doc. 09 §20.

### 8.1 El reparto

```
tableta (Lectio)                                         PC del usuario (pc/fuerza)
─────────────────                                        ──────────────────────────
:feature:strength   pantallas, pitidos                   fuerza.server  aiohttp, puerto 11435
:domain (strength)  grabar, huecos, parar, subir,        fuerza.records el mismo LFZ1, en Python
                    la sesión en vivo (LiveSession)      fuerza.storage sesiones\<id>\live-k.lfz,
:data:strength      cámara, códec, fichero LFZ1,                        upload.lfz, log.jsonl
                    emparejamiento, Room                 fuerza.replay  el PC de pega (capa D)
:data:strength-remote  OkHttp: hello, WebSocket, subida  (capa C: el detector; capa E: los clips)
```

La tableta **graba siempre**, tenga PC o no: cada fotograma que saca el códec va **primero al fichero** y después, si el directo está abierto, al PC. La red no frena nunca la grabación. El PC, en esta capa, **solo recibe y guarda**; el detector es de la capa C y los clips, de la E. El PC no guarda ningún registro de la sesión: solo el vídeo, y más adelante sus clips (doc. 10 §210).

### 8.2 La grabación: `LFZ1`

Un fichero propio y no un MP4 (G798): el MP4 de `MediaMuxer` escribe su índice al cerrar, y una sesión que el sistema mata o la batería apaga dejaría un fichero ilegible. `LFZ1` es una cabecera —`LFZ1`, la longitud y un JSON con el formato real: tamaño del fotograma codificado, rotación, espejo, fotogramas por segundo, tasa, objetivo y hora de inicio— y registros que se añaden uno detrás de otro, cada uno con su tipo (la configuración del códec o un fotograma), si es clave, **su instante en el vídeo** (el `presentationTimeUs` menos el del primer fotograma, G776), su longitud, su CRC32 y el H.264 tal cual. Se lee hasta el último registro bueno; lo de detrás es cola ignorada. En la tableta vive en `noBackupFilesDir/strength/<sesión>.lfz` (G782): fuera del respaldo, y fuera del alcance de la limpieza de cachés del sistema.

### 8.3 La captura

`StrengthCameraController` (`:data:strength`, G800): CameraX con la frontal, un `Preview` a 16:9 lo más cerca de lo pedido, con la frecuencia fija —la más cercana que admita la cámara— y, al grabar, la superficie de un `MediaCodec` H.264 en perfil Baseline, sin fotogramas B, un fotograma clave por segundo 🟦 y la tasa acotada a lo que admita el códec. **Vive en el proceso con su propio `LifecycleOwner`**, no en una pantalla. Antes de grabar, su superficie es el encuadre (`CameraXViewfinder` de `camera-compose`, en la pantalla de Fuerza); al grabar, el códec, y la pantalla enseña la sesión y no la cámara. `prepare` espera al primer fotograma codificado (6 s 🟦) para que una cámara ocupada falle antes de que exista la fila de la sesión. El fichero se sincroniza con el disco cada 2 s 🟦, en otro hilo. Lo que no está: un servicio en primer plano (G801), así que con la app en segundo plano Android le quita la cámara y la sesión acaba interrumpida.

Lo que **no prueba ningún test**, y se dice: todo el pegamento con CameraX y el códec, que Robolectric no tiene. Los tests prueban la tubería que decide qué se escribe, con una fuente de fotogramas falsa; el pegamento se vio funcionar en el emulador el 17-10-2026, con la frontal emulada y el códec por software —872 fotogramas que se decodifican enteros y salen de pie—, y lo que falta lo prueba la tableta.

### 8.4 El enlace

`:data:strength-remote` (G802), el segundo y último módulo con `INTERNET` (regla 7): OkHttp, sin proxy, sin redirecciones, sin comprimir. **Antes de cada petición y de cada conexión**, la dirección tiene que ser `http` y de la red local (`RemoteEndpoint.isLanHttp`, por la forma de la dirección y sin resolver nombres). El canal del directo no decide nada: manda lo que le dan y dice cuánto tiene sin enviar. **Los huecos los decide `:domain`** (`LiveRecording`, G808): con más de 4 MiB 🟦 sin enviar, o un envío rechazado, se tira hasta el siguiente fotograma clave, se avisa al PC (`gap`) y se cuenta un hueco; si el canal cae, se reintenta cada 10 s 🟦. La cola de OkHttp nunca pasa de 15 MiB, porque a los 16 cierra la conexión. La subida va con un cliente sin reintentos: OkHttp repetía solo un `PUT` que recibía un 408, con el trozo entero.

**Al parar** (G803): la tableta manda `stop` y espera el `ack` final 10 s 🟦. Si hubo una sola conexión, ningún hueco y el SHA-256 del PC es el del fichero, el PC tiene una copia exacta y no hace falta subir nada. Si no, la sesión queda **pendiente de subir**, y la sube la sección de Fuerza mientras está abierta (G804): reanudable, en trozos de 8 MiB 🟦, con el tamaño y el SHA-256 al final.

### 8.5 El emparejamiento y la seguridad

- **Red de casa y nada más.** La tableta solo conecta por `http` a una dirección de la red local, y el PC solo atiende a `192.168.0.0/16` y a sí mismo (otras redes, con `LECTIO_FUERZA_ALLOW`); no a la `10.0.0.0/8` entera, por la VPN del PC. Nada escucha en la tableta: es ella quien conecta.
- **Un token** que el servicio genera la primera vez y enseña en su consola, y que el usuario copia en la tableta, en «El PC». Todo menos el saludo lo pide. En la tableta va cifrado con una clave del Keystore en `noBackupFilesDir/strength/pc.bin`, fuera del respaldo (G805).
- **En claro**, como Ollama (doc. 09 G474): dentro de casa, el token y la red local hacen lo que haría un TLS con certificado propio.
- **El cortafuegos de Windows**, una regla de entrada **por puerto**, solo para el perfil privado y solo desde la subred local, **apagada** salvo mientras el servicio escucha por la wifi (§8.9). Por programa no sirve: el `pythonw` del `.venv` relanza el del sistema. Por el cable no hace falta ninguna: el servicio escucha solo en el propio PC.

### 8.6 El servicio en el PC

Python 3.13 y aiohttp, con todo fijado en `pc/fuerza/requirements.txt` y Dependabot mirándolo. `instalar.ps1` lo copia a `%LOCALAPPDATA%\LectioFuerza\servicio` con su `.venv` y el lanzador del acceso a demanda (`abrir.ps1`); `instalar-acceso.ps1` —una vez, y se pide él solo el administrador— pone el acceso directo «Lectio fuerza», que arranca el servicio **solo mientras su ventana está abierta** (§8.9, G820). Arrancarlo siempre con el PC, desde la carpeta Inicio y sin consola (`instalar-inicio.ps1`, G806), queda como opción. Guarda en `%LOCALAPPDATA%\LectioFuerza\datos`: el token, por sesión los ficheros del directo (`live-1.lfz`, `live-2.lfz`… uno por conexión), el de la subida y un `log.jsonl` con cada suceso, y un registro del servicio que rota, porque sin consola no habría dónde mirar. Sin telemetría. Si una tableta desaparece a mitad, el PC lo nota a los 30 s 🟦 (20 sin nada y 10 sin contestar al ping) y cierra su fichero, que queda legible. Sus tests (224, pytest) corren en un trabajo propio del CI, `pc-fuerza`.

### 8.7 Lo que el usuario hace una vez

Instalar el servicio, arrancarlo la primera vez en una consola para ver el token, y poner el acceso a demanda (`instalar-acceso.ps1`); y en la tableta, en Lectio dev → Fuerza → El PC, la dirección y el token, «Probar conexión» y «Guardar». **Por el cable**, que es lo que eligió el usuario (§8.9), la dirección es `127.0.0.1:11435` y la tableta va enchufada al PC con la depuración USB autorizada; por la wifi, la del PC en su red (`192.168.1.39:11435` el 17-10-2026). Para entrenar: abrir «Lectio fuerza» y, al acabar, cerrar su ventana.

### 8.8 La sesión en vivo (capa D)

Con un detector en el PC, el directo lleva también **lo que cuenta** (G813): un `analyzer` al empezar cada conexión, una `rep` cuando el PC ve su final, una `load` por cada lectura de los discos y, cada segundo como mucho, un `progress` que es **una promesa** —nada de lo que llegue después empezará antes—. El PC solo detecta; **la tableta decide** (G780): `LiveSession` (`:domain`, G816) es un actor por sesión que lee en orden, de un canal sin límite, los eventos de cada conexión adoptada, las respuestas del usuario y el final, y es lo único que escribe series, reps y dudas mientras se graba. Cierra cada serie con `LiveSegmenter`, la juzga con `SetJudge` y la escribe en una transacción (doc. 04 §9.7, doc. 03 §7.9); su vista (`LiveView`) es todo lo que la pantalla necesita para no decidir nada, y sus señales (`LiveSignal`), con instantes del vídeo, son las que hacen sonar los pitidos.

**Al parar**, en orden: la cámara; el `stop` al PC; los eventos **hasta el `ack` final**, que el canal mete en el mismo flujo detrás de todo lo anterior —así la última serie no se pierde—; la serie abierta; y el registro **definitivo** solo si no hace falta subir y el directo fue completo. Si no, sigue provisional para la pasada del fichero. Un PC sin detector no manda nada de esto, y la sesión se graba y se transmite como en la capa B.

**Para probarla sin detector**, el PC de pega (G814): `python -m fuerza serve --replay guion.jsonl` manda las reps y las lecturas de un guion según llega el vídeo, solo en `127.0.0.1` y en el 11436, con su carpeta y su token, y un analizador `replay/…` que nunca deja una sesión definitiva.

### 8.9 Por el cable o por la wifi

El PC del usuario **no deja entrar nada de su red de casa**, y es a propósito: la red privada de Windows tiene «bloquear todas las conexiones entrantes» —con eso no vale ninguna regla de permitir—, Norton 360 es el cortafuegos y Proton VPN tiene el kill switch (G820). En vez de aflojar las tres cosas, **la tableta va por el cable USB**: el lanzador «Lectio fuerza» (`abrir.ps1`) arranca el servicio **solo en `127.0.0.1`**, sin abrir ningún puerto a la red, y monta con `adb reverse` el túnel que lleva el `127.0.0.1:11435` de la tableta al del PC; lo vuelve a montar si el cable se desconecta y se reconecta, y lo quita al acabar. Para el protocolo no cambia nada: `127.0.0.1` es de la red local para `RemoteEndpoint.isLanHttp`, y el servicio admite el propio PC. De paso, la tableta carga.

**Por la wifi** (`abrir.ps1 -Wifi`), el servicio escucha en todas las interfaces y el puerto se abre **solo mientras escucha**: dos tareas programadas que `instalar-acceso.ps1` registra con privilegios altos encienden y apagan la regla, la de abrir la vigila y la apaga en cuanto el servicio deja de escuchar, y la de cerrar corre además al entrar en Windows. Lo que ejecutan va dentro de cada tarea, no en un fichero del usuario, y el servicio corre siempre sin privilegios. Para usarla hay que dejar entrar esa conexión en lo que la bloquee en el PC del usuario (`pc/fuerza/README.md` §3).

### 8.10 Los clips y el borrado (capa E)

**El PC corta un clip por serie** (G822), en MP4 con el H.264 copiado y la rotación en la matriz del `tkhd`, de su mejor copia de la grabación, y lo guarda en su carpeta de datos (`clips/<sesión>/`), donde se queda para siempre; la tableta guarda el nombre y el SHA-256 en la serie y lo **descarga para verlo**, entero y comprobado, a un fichero de su caché que borra al cerrarlo —y el primero que se guarda en cada proceso borra los que dejara uno que murió con un clip abierto (G831)—: los clips no viven en la tableta. **La grabación entera se borra solo de una sesión definitiva y solo en este orden** (G824): los clips de todas sus series, la grabación del PC (`DELETE …/recording`) y, al final, la de la tableta, si su subida ya no hace falta. Si el PC no tiene de dónde cortar un clip, no se borra nada y la grabación se vuelve a subir. Lo hace `TidyDefinitiveSessions` al abrir Fuerza y al parar una sesión que queda definitiva, nunca mientras se graba. Hoy no hay sesiones reales definitivas —no hay detector—, así que nada de esto ha borrado todavía un fichero de verdad.

### 8.11 El detector (capa C1; las dos primeras sesiones reales, 22-10-2026)

El servicio del PC lleva el detector en `pc/fuerza/fuerza/detector/`: los fotogramas de los registros `LFZ1` (PyAV), la postura (RTMPose en la gráfica, G846), el ejercicio por la postura, las reps y los eventos de `protocol.md` §3.4. **Es el mismo código para el directo y para la grabación subida** (G847): en el directo corre en otro hilo sin frenar la escritura; tras una subida que cuadra, el PC analiza el fichero entero en segundo plano y la tableta recoge el resultado (`GET …/analysis`, G850) y lo aplica con las mismas reglas que el directo. Sus dependencias van aparte del servicio (`requirements-detector.txt`), y el CI no las instala: sus tests usan un modelo de pega. Hasta la C2, el analizador es `uncalibrated/…` y ninguna sesión que analice queda definitiva (G849). En la C1 no leía la carga (G848); la lee, sin calibrar, desde la C2a (§8.12).

Desde el 22-10-2026, con las dos primeras sesiones reales delante, el detector reconoce colgado también **por las manos quietas en la barra** y no cuenta como sentadilla un ciclo de la cadera hecho **andando** (doc. 04 §9.10), y **el servicio vuelve a analizar al arrancar las grabaciones cuyo análisis es de otro analizador**: la versión del servicio sube con cada cambio del detector (0.2.0), el id del analizador la lleva dentro, y las sesiones que la tableta conserva provisionales se pasan otra vez solas (`protocol.md` §2.5; cierra G863).

Y desde la segunda entrega de la C2, el mismo día, **mide de cada rep lo que el plano frontal deja ver** (doc. 04 §9.11): el recorrido y la velocidad de la subida, con el disco de 20 kg en los soportes como escala —que da el lector de los discos, §8.12, y sin la que van a `null`—, y las dos marcas, arriba en los tres ejercicios y abajo solo en las dominadas; nunca un juicio. El servicio pasa a 0.3.0 y vuelve a analizar las grabaciones que la tableta conserva.

### 8.12 El lector de los discos (capa C2a)

La carga se lee **por el grosor de los discos**, sin colores ni tarjeta (doc. 09 G853): con la barra quieta en los soportes, el PC mide el ancho del canto de cada pila, con el diámetro común de los discos como regla, y lo compara con los grosores que trae la cabecera `LFZ1`, los que el usuario midió una vez. Vive en `pc/fuerza/fuerza/detector/discs/` y va **dentro de la tubería** (`Pipeline`), sobre los mismos fotogramas que las reps y sin estado que dure más que ella, así que el directo de una conexión sin huecos y la pasada del fichero dan los mismos `load`, y un test lo exige (G864). Con huecos o reconexiones difieren —tras un hueco la lectura siguiente sale sin `previous`, y una conexión nueva empieza con una tubería sin zonas—, y entonces la pasada del fichero sustituye al directo. No guarda nada, no aprende de las respuestas y solo usa NumPy, que `pipeline.py` importa al crear el lector: el servicio instalado sin el detector sigue arrancando. Sus piezas: `locate.py`, lo que se busca en la imagen para saber dónde está la barra —el agarre, las pilas y las mangas, y volver a encontrar una zona—; `track.py`, la cámara, la quietud, los toques y la cobertura; `measure.py`, el ancho de una pila sobre la imagen media; `configs.py`, las cargas posibles y su posterior (G858); y `reader.py`, cuándo una candidata, que nace al agarrar la barra, pasa a zona confirmada —al soltarla en los soportes o al sacarla hacia arriba; solo lee en una confirmada (G856)—, y cuándo sale un `load`, de qué barra y con qué `previous` (G857, G866, G867). Todas sus cifras, 🟦, en `DiscReaderSettings` (doc. 01 §2.20).

Cada `load` dice dos cosas aparte —la carga más probable con hasta tres alternativas, y si son los mismos discos que en la lectura anterior— y **la tableta decide** (G780, G854): `SetJudge` la da por leída, la **arrastra** de la serie de barra anterior (`LoadOrigin.CARRIED`, con la probabilidad de la raíz por el camino de «los mismos discos», G875) o la pregunta; `AnswerRules` pasa una respuesta de la carga a las arrastradas que la siguen y vuelve a juzgar las de detrás (G860, G876); y `LoadAudit` cuenta el criterio 1 de la fase (G861). El protocolo no cambia de versión (G859): el analizador pasa a `uncalibrated/…+discos-grosor1`, y su `thresholdsHash` lleva las cifras del lector. **Una grabación ya analizada no se vuelve a analizar** con el lector nuevo (G863). Para calibrarlo, la C2 tiene `python -m fuerza discs <fichero.lfz>`, que escribe lo de dentro de cada lectura por la salida estándar y nada en disco.
