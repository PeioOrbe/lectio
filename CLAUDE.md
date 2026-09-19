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
scripts/timing/.venv/Scripts/python scripts/timing/timing_check.py selftest   # análisis de timing (docs/timing-verification.md)
```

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

Sin decidir: el hueco **H6** (`SpanishSyllables.isPlausible`, fase 2) y `docs/10` §168–170; §169 y §170
son personales. Los documentos asumen "medición rigurosa" y "un resultado negativo es válido".

## Estado

Fase actual: **2 — ingesta, abierta el 19-09-2026** en la rama `fase-2-ingesta`, que sale de `main`
con la fase 1 fusionada (PR #4). Implementa `docs/05` y la biblioteca (`docs/08` §8). Plan aprobado
el 19-09-2026 con todas las recomendaciones (las ✅ de §59–§72 en `docs/10`):
- PdfBox-Android detrás de un puerto propio (§59d); el PDF escaneado se detecta y se dice, sin OCR (§60).
- Títulos como etiqueta del segmento, fuera del RSVP y del recuento (§65b); búsqueda por título y autor (§72a).
- H6: `isPlausible` valida ataques, codas y tildes sílaba a sílaba; unir palabras con la lista de 50.000
  formas de FrequencyWords 2018 (las raras siguen siendo las de fuera de las 5.000).
- Módulos nuevos `:engine:ingest` (limpiadores, Kotlin puro), `:data:ingest-pdf`, `:data:ingest-text` y
  `:feature:library`. Base de datos v2 con `text_segment` (`kind` = `CHAPTER` | `CHUNK`) y borrado lógico.
- Se lee por trozos (§68d, §69b): cada sesión es un trozo con su `segmentId`; seguir o repetir (§70d).
- Páginas y selección libre al importar (el PDF no se guarda, §28a); la selección libre, con el editor.
- Sin «velocidad sugerida» hasta la fase 5; `MIN_STEM` sigue en 3; fixtures sintéticos, sin libros reales.
- Criterio de aceptación: los fixtures de `docs/05` §7 (sin EPUB) contra su `.expected.txt`, un PDF del
  usuario importado, revisado y leído por trozos en su móvil, y el CI entero en verde.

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

Abierto al cerrar, por orden de urgencia:
- `session.charsPresented` suma la longitud del núcleo de cada palabra (guiones y signos internos
  incluidos) y `TextMetrics.charCount` solo letras y cifras: mismas palabras, otra unidad. Igualarlas
  antes de la fase 3, cuando las sesiones cuentan.
- La poda de muestras a los 6 meses (`docs/10` §29b) no tiene tarea programada que llame a
  `TimingDao.pruneRecordedBefore`.
- La ventana de 30 minutos para retomar (§103d) cuenta desde `startedAt`, no desde la última
  lectura: una sesión leída 25 minutos solo se puede retomar 5. Revisar la decisión.
- De `docs/07`, sin implementar: §39d (pulsación larga de ← para retroceder un párrafo), §107d (abrir
  el panel también al pausar) y el aviso de TalkBack de §10.
- `displayRefreshHz` se lee después de pedir el modo de más refresco; si el cambio de modo llega
  tarde, el periodo de fotograma guardado sería el anterior.
- Fase 2: 5.000 formas pueden quedarse cortas para reunir palabras cortadas a final de línea
  (`docs/05` §3.4); `MIN_STEM = 3` deja fuera «acción» y «nación» de los sufijos de abstracción.
- Fase 5: bloques con distinta configuración o texto dentro de una sesión (`docs/07` §7.1), que se
  rellenan copiando los de la sesión mientras valga G12; la consulta de la curva de §6 filtra por
  `timingValid` y no por `excludedFromAnalysis`.
- Fase 8: el esbozo de `ExperimentRunner` en `docs/08` §3.1 usa `SplitMix64Random`, que vive en
  `:engine:orp`; es una propuesta, no una decisión.
- Sin decidir: H6, y `docs/10` §168–170.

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
